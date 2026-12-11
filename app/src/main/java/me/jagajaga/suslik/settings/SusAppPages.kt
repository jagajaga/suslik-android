/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.notify.SusNotifier
import me.jagajaga.suslik.notify.SusPush
import me.jagajaga.suslik.ui.SusStrings
import me.jagajaga.suslik.ui.SusUpdater
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibFilesManager
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.data.InlineResultCommon
import org.thunderdog.challegram.widget.FileProgressComponent
import org.drinkless.tdlib.TdApi
import me.jagajaga.suslik.core.DeviceUpdates
import me.jagajaga.suslik.core.LocalChanges
import me.jagajaga.suslik.core.Updates

/** Replies are notified by SusNotifier, not Telegram X's pipeline; Android owns sound, vibration and style. */
// feature: settings.notifications
class SusNotificationsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikNotificationsPage
  override fun getName(): CharSequence = str(SusStrings.NOTIFICATIONS)

  private var blocked = false

  private fun isBlocked() = context().getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == false

  override fun items(): List<ListItem> = buildList {
    blocked = isBlocked()
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (blocked) {
      add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikNotifySettings, R.drawable.baseline_error_24, str(SusStrings.NOTIFY_BLOCKED), false).setTextColorId(ColorId.textNegative))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
    }
    add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikNotifyOn, 0, str(SusStrings.NOTIFY_ENABLED), false))
    add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
    add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikNotifyText, 0, str(SusStrings.NOTIFY_PREVIEW), false))
    add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
    add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_inApp_chatSounds, 0, str(SusStrings.NOTIFY_IN_CHAT), false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikNotifySoundPage, 0, str(SusStrings.NOTIFY_SOUND_STYLE), false))
    add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikNotifySettings, 0, str(SusStrings.NOTIFY_SYSTEM), false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.NOTIFY_SOUND_STYLE_HINT), false))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (SusPush.isActive(context())) {
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikNotifyPushState, 0, str(SusStrings.NOTIFY_PUSH), false))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.NOTIFY_PUSH_HINT), false))
    } else {
      add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikNotifyKeepConnected, 0, str(SusStrings.NOTIFY_BACKGROUND), false))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.NOTIFY_BACKGROUND_HINT), false))
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val c = context()
    when (item.id) {
      R.id.btn_suslikNotifyOn -> view.toggler.setRadioEnabled(SusNotifier.isEnabled(c), isUpdate)
      R.id.btn_suslikNotifyText -> view.toggler.setRadioEnabled(SusNotifier.isPreviewEnabled(c), isUpdate)
      R.id.btn_suslikNotifyKeepConnected -> view.toggler.setRadioEnabled(SusNotifier.isKeepConnected(c), isUpdate)
      R.id.btn_inApp_chatSounds -> view.toggler.setRadioEnabled(tdlib.notifications().areInAppChatSoundsEnabled(), isUpdate)
      R.id.btn_suslikNotifyPushState -> view.setData(str(SusStrings.NOTIFY_PUSH_VALUE))
    }
  }

  override fun onFocus() {
    super.onFocus()
    if (ready && isBlocked() != blocked) rebuild() // back from Android's page
  }

  override fun onClick(v: View) {
    val c = context()
    when (v.id) {
      R.id.btn_suslikNotifyOn -> {
        SusNotifier.setEnabled(c, adapter.toggleView(v))
        (c as? org.thunderdog.challegram.MainActivity)?.suslikUpdateBadge()
      }
      R.id.btn_suslikNotifyText -> SusNotifier.setPreviewEnabled(c, adapter.toggleView(v))
      R.id.btn_suslikNotifyKeepConnected -> {
        SusNotifier.setKeepConnected(c, adapter.toggleView(v))
        (c as? org.thunderdog.challegram.MainActivity)?.suslikUpdateBadge()
      }
      R.id.btn_inApp_chatSounds -> {
        tdlib.notifications().toggleInAppChatSoundsEnabled()
        refresh(R.id.btn_inApp_chatSounds)
      }
      R.id.btn_suslikNotifySoundPage -> openSystem(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, SusNotifier.CHANNEL_MESSAGES))
      R.id.btn_suslikNotifySettings -> openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
    }
  }
}

/** What downloaded files take on this device, clearing them, and when files download by themselves. */
// feature: settings.storage
class SusStorageController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikStoragePage
  override fun getName(): CharSequence = str(SusStrings.STORAGE)

  private var used = -1L
  private var clearing = false

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikStorageSize, R.drawable.baseline_data_usage_24, str(SusStrings.STORAGE_USED), false))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikStorageWipe, R.drawable.baseline_delete_24, str(SusStrings.CLEAR_CACHE), false).setTextColorId(ColorId.textNegative))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.STORAGE_HINT), false))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikAutoDl, R.drawable.baseline_file_download_24, str(SusStrings.AUTO_DOWNLOAD), false))
    if (tdlib.files().suslikAutoDownloadMode != TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikAutoDlMax, R.drawable.baseline_tune_24, str(SusStrings.AUTO_DL_LIMIT), false))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.AUTO_DL_HINT), false))
  }

  private fun modeName(mode: Int) = str(when (mode) {
    TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_ALWAYS -> SusStrings.AUTO_DL_ALWAYS
    TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_WIFI -> SusStrings.AUTO_DL_WIFI
    TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER -> SusStrings.AUTO_DL_NEVER
    else -> SusStrings.AUTO_DL_DEFAULT
  })

  private fun limitName(limit: Int): String =
    if (limit == TdlibFilesManager.DOWNLOAD_LIMIT_NONE) str(SusStrings.NO_LIMIT) else TdlibFilesManager.getDownloadLimitString(limit)

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    when (item.id) {
      R.id.btn_suslikStorageSize -> view.setData(if (used < 0) str(SusStrings.LOADING) else formatSize(used))
      R.id.btn_suslikAutoDl -> view.setData(modeName(tdlib.files().suslikAutoDownloadMode))
      R.id.btn_suslikAutoDlMax -> view.setData(limitName(tdlib.files().suslikAutoDownloadLimit))
    }
  }

  override fun onReady() = loadSize()

  private fun loadSize() = api("GET", "local:cache-size") { j -> used = j.optLong("bytes"); refresh(R.id.btn_suslikStorageSize) }

  override fun onClick(v: View) {
    val files = tdlib.files()
    when (v.id) {
      R.id.btn_suslikStorageWipe -> if (!clearing) confirm(str(SusStrings.STORAGE_CLEAR_CONFIRM), str(SusStrings.CLEAR_CACHE), R.drawable.baseline_delete_24) {
        clearing = true
        api("POST", "local:clear-cache") {
          clearing = false
          UI.showToast(str(SusStrings.CACHE_CLEARED), Toast.LENGTH_SHORT)
          used = -1
          refresh(R.id.btn_suslikStorageSize)
          loadSize()
        }
      }
      R.id.btn_suslikAutoDl -> {
        val modes = intArrayOf(TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_ALWAYS, TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_WIFI, TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER)
        choose(modes.map(::modeName)) { i -> files.setSuslikAutoDownload(modes[i], files.suslikAutoDownloadLimit); rebuild() }
      }
      R.id.btn_suslikAutoDlMax -> {
        val limits = intArrayOf(TdlibFilesManager.DOWNLOAD_LIMIT_5MB, TdlibFilesManager.DOWNLOAD_LIMIT_15MB, TdlibFilesManager.DOWNLOAD_LIMIT_50MB,
          TdlibFilesManager.DOWNLOAD_LIMIT_100MB, TdlibFilesManager.DOWNLOAD_LIMIT_500MB, TdlibFilesManager.DOWNLOAD_LIMIT_NONE)
        choose(limits.map(::limitName)) { i -> files.setSuslikAutoDownload(files.suslikAutoDownloadMode, limits[i]); refresh(R.id.btn_suslikAutoDlMax) }
      }
    }
  }
}

/**
 * The server's release (GET /api/v1/updates: running, latest; owner only, so a 403 leaves the section out),
 * then this app: version, check now, the new version's download (Telegram X's file row: arrow, progress arc with a cross, retry,
 * install; "12.3 of 29.2 MB · 1.2 MB/s · 15 s left"), and what happens by itself; what's new (the server's, then this app's)
 * comes last. The paired devices (devices) follow the server: each one's version and how up to date it is. When this
 * phone itself has fallen far behind, the page opens with that and a button that installs the update. Under the
 * server, its release channel (Stable / Upstream; a server that sends none shows no row): changing it PUTs
 * /api/v1/updates/channel, then reads the page again; a refusal is said under the row.
 */
// feature: updates
class SusUpdatesController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikUpdates
  override fun getName(): CharSequence = str(SusStrings.UPDATES)

  private var shownState = -1
  private var row: InlineResultCommon? = null
  private var rowCode = 0L
  private val onChange = Runnable { onUpdateChanged() }
  /** The server's answer: null until it comes (or a 403: not his to see); [Updates.unsupported] for an older server. */
  private var server: Updates? = null
  private var serverError: String? = null
  /** The last channel change's refusal, in words; null: none. */
  private var channelError: String? = null
  private var channelSaving = false

  private fun appVersion(): String {
    val c = context()
    return runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName.orEmpty() }.getOrDefault("")
  }

  private fun appBuild(): Long {
    val c = context()
    return runCatching { c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode }.getOrDefault(0L)
  }

  private fun loadServer() {
    me.jagajaga.suslik.ui.SusApi.callCoded("GET", Updates.PATH, null) { text, err ->
      UI.post {
        if (isDestroyed) return@post
        when {
          text != null -> runCatching { Updates.parse(text) }
            .onSuccess { server = it; serverError = null }
            .onFailure { serverError = "Couldn't read the server's answer" }
          err?.status == 404 -> { server = Updates.unsupported(); serverError = null }
          // say why the server's section is missing, never just leave it out
          err?.status == 403 || err?.status == 401 -> { server = null; serverError = "Only the server's owner sees its updates" }
          else -> serverError = "Couldn't check your server for updates. " + me.jagajaga.suslik.core.PlainReason.of(err?.status ?: 0, err?.message)
        }
        rebuild()
      }
    }
  }

  /** This phone far behind (its own entry in devices): said first, with the way out right under it. */
  private fun MutableList<ListItem>.addSelfWarning() {
    val d = DeviceUpdates.selfWarning(server?.devices) ?: return
    addCard(listOf(
      ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikUpdateSelf, R.drawable.baseline_error_24, "", false).setData(d),
      ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateInstall, R.drawable.baseline_system_update_24, DeviceUpdates.INSTALL, false)))
  }

  /** Your devices: each paired device's version and state, in words (never the server's state name). */
  private fun MutableList<ListItem>.addDevices() {
    val devices = server?.devices.orEmpty()
    if (devices.isEmpty()) return
    addHeader(DeviceUpdates.HEADER)
    addCard(devices.map { d ->
      ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikUpdateDevice, deviceIcon(d), "", false).setData(d)
    })
  }

  private fun deviceIcon(d: DeviceUpdates.Device) = when {
    DeviceUpdates.warns(d) -> R.drawable.baseline_error_24
    d.state == DeviceUpdates.State.CURRENT -> R.drawable.baseline_check_circle_24
    d.state == DeviceUpdates.State.BEHIND -> R.drawable.baseline_update_24
    else -> R.drawable.baseline_devices_other_24
  }

  /** Far behind: the warning's amber; one release short: the page's neutral blue, no warning. */
  private fun deviceTile(d: DeviceUpdates.Device) = when (d.state) {
    DeviceUpdates.State.STUCK -> LocalChangeTiles.WAITING
    DeviceUpdates.State.CURRENT -> FIXED_TILE
    DeviceUpdates.State.BEHIND -> NEW_TILE
    else -> GREY_TILE
  }

  /** "Install the update": the app's own update flow, from wherever it is (never cancels a download under way). */
  private fun installUpdate() {
    when (SusUpdater.state()) {
      SusUpdater.DOWNLOADING, SusUpdater.CHECKING -> Unit
      SusUpdater.AVAILABLE, SusUpdater.FAILED, SusUpdater.READY -> SusUpdater.act(context())
      else -> SusUpdater.check(this, true)
    }
  }

  private fun MutableList<ListItem>.addServer() {
    val s = server
    val error = serverError
    if (s == null && error == null) return
    addHeader("Server")
    if (s == null) {
      addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateServerState, R.drawable.baseline_error_24, error!!, false)))
      return
    }
    val state = s.state()
    if (state == Updates.State.UNSUPPORTED) {
      addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateServerState, R.drawable.baseline_info_24, s.statusTitle(), false)))
      return
    }
    addCard(buildList {
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikUpdateServer, R.drawable.baseline_storage_24, s.runningLine(), false)
        .setStringValue(s.latestLine(System.currentTimeMillis())))
      // the install's own code changes, kept on top of each release; "Update waiting" when one holds an update back
      s.local?.takeIf { it.changes.isNotEmpty() }?.let { local ->
        add(if (local.blocking()) {
          ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikUpdateLocal, R.drawable.baseline_code_24, local.countLine(), false)
            .setStringValue(LocalChanges.UPDATE_WAITING)
        } else {
          ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateLocal, R.drawable.baseline_code_24, local.countLine(), false)
        })
      }
      if (s.showsStatus()) {
        add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateServerState, stateIcon(state), s.statusTitle(), false)
          .setIntValue(state.ordinal))
      }
    })
    if (s.local?.drift == true) addNote(LocalChanges.DRIFT, ColorId.textNegative)
    s.updateNowNote()?.let { addNote(it) }
  }

  /** The server's release channel: one row with its value, the refusal of the last change, what the channels mean. */
  private fun MutableList<ListItem>.addChannel() {
    val channel = server?.channel ?: return
    addCard(listOf(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikUpdateChannel, R.drawable.baseline_tune_24,
      Updates.CHANNEL_TITLE, false).setStringValue(Updates.channelName(channel))))
    channelError?.let { addNote(it, ColorId.textNegative) }
    addNote(Updates.CHANNEL_HINT)
  }

  private fun pickChannel() {
    val current = server?.channel ?: return
    if (channelSaving) return
    choose(Updates.CHANNELS.map(Updates::channelName)) { i ->
      val picked = Updates.CHANNELS[i]
      if (picked != current) setChannel(picked)
    }
  }

  private fun setChannel(channel: String) {
    channelSaving = true
    channelError = null
    rebuild()
    me.jagajaga.suslik.ui.SusApi.callCoded("PUT", Updates.CHANNEL_PATH, Updates.channelBody(channel)) { text, err ->
      UI.post {
        if (isDestroyed) return@post
        channelSaving = false
        if (text != null) {
          // the server's own answer is what the page shows: read it all again
          loadServer()
        } else {
          channelError = Updates.channelRefused(err?.status ?: 0, err?.code, err?.message)
          rebuild()
        }
      }
    }
  }

  /** The server's notes, near the end of the page (after this app's controls): what's new in its build or releases. */
  private fun MutableList<ListItem>.addServerNotes() {
    val s = server ?: return
    if (s.state() == Updates.State.UNSUPPORTED) return
    // a development build: what changed in it, by day (newest first)
    val days = s.shownDays()
    if (days.isNotEmpty()) {
      addHeader(Updates.WHATS_NEW_IN_BUILD)
      addNotes(days.map { Notes(R.drawable.baseline_today_24, NEW_TILE, dayTitle(it.date), it.items) })
    }
    // a release: what the coming ones bring, or what the running one brought
    for (r in s.shownReleases()) {
      val blocks = mutableListOf<Notes>()
      if (r.added.isNotEmpty()) blocks += Notes(R.drawable.baseline_star_24, NEW_TILE, "New", r.added)
      if (r.fixed.isNotEmpty()) blocks += Notes(R.drawable.baseline_build_24, FIXED_TILE, "Fixed", r.fixed)
      if (r.security.isNotEmpty()) blocks += Notes(R.drawable.baseline_security_24, SECURITY_TILE, "Security", r.security)
      if (blocks.isEmpty()) continue // nothing to say: no section
      addHeader(s.releaseHeader(r))
      addNotes(blocks)
    }
  }

  /** This app's notes: what the installed version brought, and what a newer one the server offers brings. */
  private fun MutableList<ListItem>.addAppNotes() {
    val s = server ?: return
    val version = appVersion()
    s.offeredAppNotes(version)?.let { r ->
      addHeader(Updates.whatsNewInApp(r.version))
      addNotes(listOf(Notes(R.drawable.baseline_today_24, NEW_TILE, appTitle(r), r.notes)))
    }
    s.appNotes(version)?.let { r ->
      addHeader(Updates.IN_THIS_VERSION)
      addNotes(listOf(Notes(R.drawable.baseline_today_24, GREY_TILE, appTitle(r), r.notes)))
    }
  }

  /** "2 December" (this year) or "28 November 2025", in the app's language ([me.jagajaga.suslik.core.When]). */
  private fun dayTitle(ymd: String): String = me.jagajaga.suslik.core.When.longDay(ymd, me.jagajaga.suslik.core.When.local()) ?: ymd

  /** An app build's card title: its date, else its version. */
  private fun appTitle(r: Updates.AppRelease): String =
    r.date?.let { dayTitle(it) } ?: Updates.appVersionLine(r.version)

  /** A block of notes: its title row (icon on its tile, "New" or a date) and the bullets under it. */
  private class Notes(val icon: Int, val tile: Int, val title: String, val items: List<String>)

  /** [blocks] on one card: each title row with its bullets right under it, a separator between blocks. */
  private fun MutableList<ListItem>.addNotes(blocks: List<Notes>) {
    if (blocks.isEmpty()) return
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    blocks.forEachIndexed { i, b ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateNotes, b.icon, b.title, false).setIntValue(b.tile))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikUpdateNoteLines).setData(b.items))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun createRow(): View = SusNotesView(context()).apply {
    id = R.id.btn_suslikUpdateNoteLines
    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(this, ColorId.filling, this@SusUpdatesController)
  }

  @Suppress("UNCHECKED_CAST")
  override fun bindRow(item: ListItem, view: View) {
    (item.data as? List<String>)?.let { (view as SusNotesView).setItems(it) }
  }

  private fun stateIcon(state: Updates.State) = when (state) {
    Updates.State.UP_TO_DATE -> R.drawable.baseline_check_circle_24
    Updates.State.UPDATE_AVAILABLE -> R.drawable.baseline_update_24
    Updates.State.CHECK_FAILED -> R.drawable.baseline_error_24
    else -> R.drawable.baseline_info_24
  }

  private fun stateTile(state: Updates.State) = when (state) {
    Updates.State.UP_TO_DATE -> 0xFF4CAF50.toInt()
    Updates.State.UPDATE_AVAILABLE -> 0xFF3390EC.toInt()
    Updates.State.CHECK_FAILED -> 0xFFE5484D.toInt()
    else -> GREY_TILE
  }

  private fun hasRow(state: Int) = SusUpdater.release() != null && state != SusUpdater.IDLE && state != SusUpdater.CHECKING

  private fun updateRow(): InlineResultCommon? {
    val r = SusUpdater.release() ?: return null
    if (row == null || rowCode != r.code) {
      rowCode = r.code
      row = InlineResultCommon(context(), tdlib, "suslik-update-${r.code}", context().getString(R.string.AppName) + " " + r.shortName(),
        ColorId.file, R.drawable.baseline_file_download_24, R.drawable.baseline_system_update_24,
        object : FileProgressComponent.SimpleListener {
          override fun onClick(c: FileProgressComponent, view: View, file: TdApi.File?, messageId: Long): Boolean {
            SusUpdater.act(context())
            return true
          }
        })
    }
    return row!!.also { fill(it) }
  }

  private fun fill(r: InlineResultCommon) {
    val fileState = when (SusUpdater.state()) {
      SusUpdater.DOWNLOADING -> TdlibFilesManager.STATE_IN_PROGRESS
      SusUpdater.FAILED -> TdlibFilesManager.STATE_FAILED
      SusUpdater.READY -> TdlibFilesManager.STATE_DOWNLOADED_OR_UPLOADED
      else -> TdlibFilesManager.STATE_PAUSED
    }
    r.suslikSetDownload(fileState, SusUpdater.done(), SusUpdater.total(), *SusUpdater.lines())
  }

  override fun items(): List<ListItem> = buildList {
    val mode = SusUpdater.mode(context())
    val state = SusUpdater.state()
    shownState = state
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addSelfWarning()
    addServer()
    addChannel()
    addDevices()
    if (server != null || serverError != null) addHeader("This app")
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikUpdateVersion, R.drawable.baseline_info_24, Updates.appVersionLine(appVersion()), false))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateCheck, R.drawable.baseline_system_update_24,
      if (state == SusUpdater.CHECKING) "Checking for updates…" else str(SusStrings.CHECK_UPDATES), false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    val update = if (hasRow(state)) updateRow() else null
    if (update != null) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, "New version", false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_CUSTOM_INLINE, R.id.btn_suslikUpdateRow).setData(update))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, when (state) {
        SusUpdater.DOWNLOADING -> "You can leave this screen: the download goes on, with its progress in the notifications. The file is checked before it is installed."
        SusUpdater.FAILED -> "Retrying continues from where the download stopped."
        SusUpdater.READY -> "The file's size and checksum match the published version."
        else -> "Tap to download. You can leave this screen while it downloads."
      }, false))
    }
    add(ListItem(ListItem.TYPE_HEADER, 0, 0, str(SusStrings.UPDATE_MODE), false).setTextColorId(ColorId.textNeutral))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikOption0, 0, str(SusStrings.UPDATE_MODE_ASK), R.id.btn_suslikUpdateMode, mode == SusUpdater.MODE_ASK))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikOption1, 0, str(SusStrings.UPDATE_MODE_WIFI), R.id.btn_suslikUpdateMode, mode == SusUpdater.MODE_WIFI))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikOption2, 0, str(SusStrings.UPDATE_MODE_OFF), R.id.btn_suslikUpdateMode, mode == SusUpdater.MODE_OFF))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.UPDATE_MODE_HINT), false))
    // What's new comes last, after the status and the controls: the server's, then this app's.
    addServerNotes()
    addAppNotes()
    // room under the last card, as the page's top has
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
  }

  /** A new state rebuilds the rows (header, hint); progress only redraws the file row. */
  private fun onUpdateChanged() {
    if (!ready) return
    if (SusUpdater.state() != shownState) rebuild() else row?.let { fill(it) }
  }

  override fun onReady() {
    SusUpdater.addListener(onChange)
    if (me.jagajaga.suslik.settings.SusDemo.isActive) me.jagajaga.suslik.core.DemoUpdates.appVersion = appVersion()
    loadServer()
    if (SusUpdater.state() != shownState) rebuild()
  }

  override fun onFocus() {
    super.onFocus()
    // back from Local changes after acting on one: the server's answer changed
    if (ready && SusLocalChangesController.acted) {
      SusLocalChangesController.acted = false
      loadServer()
    }
  }

  override fun destroy() {
    super.destroy()
    SusUpdater.removeListener(onChange)
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    // one-line rows and options wrap rather than cut a label short (a 720-wide phone)
    if (item.viewType == ListItem.TYPE_SETTING || item.viewType == ListItem.TYPE_RADIO_OPTION) view.setAllowMultiLineName(true)
    when (item.id) {
      R.id.btn_suslikUpdateSelf -> (item.data as? DeviceUpdates.Device)?.let { d ->
        val detail = DeviceUpdates.selfDetail(d, System.currentTimeMillis() / 1000L)
        multiline(view, LocalChangeTiles.WAITING, DeviceUpdates.selfLine(d), detail, listOf(DeviceUpdates.selfLine(d), detail).filter { it.isNotEmpty() }.joinToString(", "))
      }
      R.id.btn_suslikUpdateInstall -> view.setSuslikIconTile(NEW_TILE)
      R.id.btn_suslikUpdateDevice -> (item.data as? DeviceUpdates.Device)?.let { d ->
        val title = DeviceUpdates.title(d)
        val lines = DeviceUpdates.lines(d, System.currentTimeMillis() / 1000L)
        multiline(view, deviceTile(d), title, lines, "$title, " + lines.replace("\n", ", "))
      }
      R.id.btn_suslikUpdateNotes -> view.setSuslikIconTile(item.intValue)
      R.id.btn_suslikUpdateVersion -> {
        view.setSuslikIconTile(GREY_TILE)
        val offered = server?.takeIf { it.appUpdate(appVersion()) }?.androidVersion
        view.setData(if (offered != null) Updates.appUpdateLine(Updates.plain(offered)) else "Build ${appBuild()}")
        view.setDataColorId(if (offered != null) ColorId.textNeutral else 0)
      }
      R.id.btn_suslikUpdateCheck -> view.setSuslikIconTile(0xFF3390EC.toInt())
      R.id.btn_suslikUpdateServer -> {
        view.setSuslikIconTile(GREY_TILE)
        view.setData(item.stringValue)
      }
      R.id.btn_suslikUpdateChannel -> {
        view.setSuslikIconTile(GREY_TILE)
        view.setData(if (channelSaving) "Changing…" else item.stringValue)
      }
      R.id.btn_suslikUpdateServerState -> {
        val state = server?.state()
        view.setSuslikIconTile(when {
          state == null -> 0xFFE5484D.toInt()
          server?.updateBlocked() == true -> LocalChangeTiles.WAITING
          else -> stateTile(state)
        })
      }
      // amber while an update waits on one of them
      R.id.btn_suslikUpdateLocal -> {
        val waiting = server?.local?.blocking() == true
        view.setSuslikIconTile(if (waiting) LocalChangeTiles.WAITING else GREY_TILE)
        if (waiting) {
          view.setData(item.stringValue)
          view.setDataColorId(ColorId.textNegative)
        }
      }
    }
  }

  private companion object {
    val GREY_TILE = 0xFF8E99A4.toInt()
    val NEW_TILE = 0xFF3390EC.toInt()
    val FIXED_TILE = 0xFF4CAF50.toInt()
    val SECURITY_TILE = 0xFF5B6CD8.toInt()
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikUpdateCheck -> SusUpdater.check(this, true)
      R.id.btn_suslikUpdateInstall -> installUpdate()
      // the server offers a newer build: the in-app update finds and downloads it
      R.id.btn_suslikUpdateVersion -> if (server?.appUpdate(appVersion()) == true) SusUpdater.check(this, true)
      R.id.btn_suslikUpdateRow -> SusUpdater.act(context())
      R.id.btn_suslikUpdateChannel -> pickChannel()
      R.id.btn_suslikUpdateLocal -> navigateTo(SusLocalChangesController(context(), tdlib))
      R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2 -> {
        adapter.processToggle(v)
        SusUpdater.setMode(context(), when (v.id) {
          R.id.btn_suslikOption0 -> SusUpdater.MODE_ASK
          R.id.btn_suslikOption1 -> SusUpdater.MODE_WIFI
          else -> SusUpdater.MODE_OFF
        })
      }
    }
  }
}
