/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.jagajaga.meetingsync.FileEntry
import me.jagajaga.meetingsync.Folder
import me.jagajaga.meetingsync.Monitor
import me.jagajaga.meetingsync.NetworkMode
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.Selection
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.meetingsync.UploadBook
import me.jagajaga.suslik.meetings.SusUploads
import me.jagajaga.suslik.core.NotifyHealth
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.meetings.SusMeetings
import me.jagajaga.suslik.notify.SusNotifier
import me.jagajaga.suslik.notify.SusPush
import me.jagajaga.suslik.ui.SusPasskeys
import me.jagajaga.suslik.ui.SusStrings
import me.jagajaga.suslik.ui.SusUpdater
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibFilesManager
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.SettingsThemeController
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Suslik's one Settings page (Compose inside Telegram X's navigation, so Appearance and Interface open over it
 * and Back returns here): account, server, passkeys, devices; notifications; chats appearance; meetings
 * (recordings folder, upload network, shrinking); storage; updates; sign-out.
 */
class SusSettingsController(context: Context, tdlib: Tdlib) : ViewController<Void>(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSettings
  override fun getName(): CharSequence = s(SusStrings.SETTINGS)

  private fun s(id: Int) = SusStrings.get(id)

  private var ui by mutableStateOf(SettingsUi())
  private var palette by mutableStateOf(themePalette())
  private val host = Host()
  private var pickFolder: ActivityResultLauncher<Uri?>? = null
  private var askAudio: ActivityResultLauncher<Array<String>>? = null
  private var owner = false

  /** Composition owner of this page: alive from its view's creation to the controller's end. */
  private class Host : LifecycleOwner {
    val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
  }

  override fun onCreateView(context: Context): View {
    val activity = context()
    val registry = activity.activityResultRegistry
    pickFolder = registry.register("suslik-settings-folder", ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) onFolderChosen(uri) }
    askAudio = registry.register("suslik-settings-audio", ActivityResultContracts.RequestMultiplePermissions()) {
      refreshLocal()
      if (SusUploads.isEnabled(context())) offerExisting()
    }
    host.registry.currentState = Lifecycle.State.STARTED
    val view = ComposeView(context)
    view.setViewTreeLifecycleOwner(host)
    view.setViewTreeSavedStateRegistryOwner(activity)
    view.setViewTreeViewModelStoreOwner(activity)
    view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(host.registry))
    view.setContent { SettingsContent(ui, actions, palette) }
    refreshLocal()
    load()
    // Every upload state change (the worker runs in this process) redraws "Sent from this phone".
    host.lifecycleScope.launch { Prefs.changes.collect { refreshLocal() } }
    return view
  }

  override fun onFocus() {
    super.onFocus()
    host.registry.currentState = Lifecycle.State.RESUMED
    palette = themePalette() // back from Appearance: the theme may have changed
    refreshLocal()
    loadCacheSize()
    loadServerRows()
  }

  override fun onBlur() {
    super.onBlur()
    if (host.registry.currentState.isAtLeast(Lifecycle.State.STARTED)) host.registry.currentState = Lifecycle.State.STARTED
  }

  override fun onActivityResume() {
    super.onActivityResume()
    refreshLocal() // back from Android's notification or permission pages
  }

  override fun destroy() {
    super.destroy()
    pickFolder?.unregister()
    askAudio?.unregister()
    if (host.registry.currentState.isAtLeast(Lifecycle.State.CREATED)) host.registry.currentState = Lifecycle.State.DESTROYED
  }

  private fun themePalette() = SettingsPalette(
    background = c(ColorId.background), filling = c(ColorId.filling), pressed = c(ColorId.fillingPressed), text = c(ColorId.text),
    textLight = c(ColorId.textLight), accent = c(ColorId.textNeutral), negative = c(ColorId.textNegative), icon = c(ColorId.icon),
    separator = c(ColorId.separator), description = c(ColorId.background_textLight),
    togglerOn = c(ColorId.togglerActive), togglerOnTrack = c(ColorId.togglerActiveBackground),
    togglerOff = c(ColorId.togglerInactive), togglerOffTrack = c(ColorId.togglerInactiveBackground),
  )

  private fun c(id: Int) = Color(Theme.getColor(id))

  // ---- data ----

  private fun api(method: String, path: String, body: String? = null, onJson: (JSONObject) -> Unit) {
    tdlib.client().send(SusFunctions.Api(method, path, body)) { r ->
      UI.post {
        if (isDestroyed) return@post
        when (r) {
          is TdApi.Text -> runCatching { onJson(JSONObject(r.text)) }.onFailure { UI.showToast(it.message, Toast.LENGTH_SHORT) }
          is TdApi.Error -> UI.showToast(r.message, Toast.LENGTH_LONG)
        }
      }
    }
  }

  private fun date(unixSeconds: Long): String = if (unixSeconds <= 0) "" else
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(Date(unixSeconds * 1000L))

  private fun load() {
    tdlib.client().send(SusFunctions.GetServerUrl()) { r ->
      if (r is TdApi.Text) UI.post { if (!isDestroyed) ui = ui.copy(server = r.text) }
    }
    api("GET", "/api/v1/me") { j ->
      owner = j.optJSONObject("user")?.optLong("id") == 1L
      ui = ui.copy(account = j.optString("account").ifEmpty { j.optJSONObject("owner")?.optString("name").orEmpty() })
      refreshLocal()
    }
    loadPasskeys()
    loadDevices()
    loadCacheSize()
  }

  private fun loadPasskeys() = api("GET", "/api/v1/passkeys") { j ->
    ui = ui.copy(passkeys = entries(j.optJSONArray("passkeys")) { o ->
      Entry(o.optString("id"), o.optString("name", "Passkey"), s(SusStrings.ADDED) + date(o.optLong("created_at")))
    })
  }

  private fun loadDevices() = api("GET", "/api/v1/devices") { j ->
    ui = ui.copy(devices = entries(j.optJSONArray("devices")) { o ->
      val current = o.optBoolean("current")
      Entry(o.optLong("id").toString(), o.optString("name", "Android"),
        if (current) s(SusStrings.THIS_DEVICE) else s(SusStrings.LAST_SEEN) + date(o.optLong("last_seen_at")), current)
    })
  }

  private fun entries(a: JSONArray?, f: (JSONObject) -> Entry): List<Entry> =
    (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let(f) }

  private fun loadCacheSize() = api("GET", "local:cache-size") { j ->
    ui = ui.copy(cacheSize = String.format(Locale.ROOT, "%.1f MB", j.optLong("bytes") / 1048576.0))
  }

  /** Everything kept on the phone: re-read when the page comes back. */
  private fun refreshLocal() {
    if (isDestroyed) return
    val ctx = context()
    (ctx as? org.thunderdog.challegram.MainActivity)?.suslikUpdateBadge()
    val nm = ctx.getSystemService(NotificationManager::class.java)
    val files = tdlib.files()
    val mode = files.suslikAutoDownloadMode
    ui = ui.copy(
      notify = NotifyUi(
        problem = when (SusNotifier.problem(ctx)) {
          NotifyHealth.Problem.BLOCKED -> s(SusStrings.NOTIFY_BLOCKED)
          NotifyHealth.Problem.CHANNEL_BLOCKED -> s(SusStrings.NOTIFY_CHANNEL_BLOCKED)
          NotifyHealth.Problem.NO_DELIVERY -> s(SusStrings.NOTIFY_NO_DELIVERY)
          NotifyHealth.Problem.NONE -> null
        }, enabled = SusNotifier.isEnabled(ctx),
        preview = SusNotifier.isPreviewEnabled(ctx), chatSounds = tdlib.notifications().areInAppChatSoundsEnabled(),
        googlePush = SusPush.isActive(ctx), background = SusNotifier.isKeepConnected(ctx),
      ),
      meetings = if (owner) meetingsUi(ctx) else null,
      autoDownload = autoDownloadName(mode),
      autoDownloadLimit = if (mode == TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER) null else limitName(files.suslikAutoDownloadLimit),
      version = versionName(ctx),
      updateMode = updateModeName(SusUpdater.mode(ctx)),
    )
  }

  private fun meetingsUi(ctx: Context): MeetingsUi {
    val prefs = Prefs(ctx)
    val default = prefs.treeUri == null
    return MeetingsUi(
      folder = if (default) s(SusStrings.MEET_DEFAULT_FOLDER) else prefs.folderLabel,
      needsPermission = default && !Folder.canReadMedia(ctx), usingDefault = default,
      network = networkName(prefs.network), shrink = prefs.shrink,
      uploading = SusUploads.isEnabled(ctx), otherApp = SusUploads.otherAppInstalled(ctx),
      rows = UploadBook.rows(prefs.uploads(), serverRows, System.currentTimeMillis()).take(15),
    )
  }

  /** What the server has done with this phone's uploads since (processing, processed, failed). */
  private var serverRows: List<RemoteRecording>? = null

  private fun loadServerRows() {
    if (!owner || Prefs(context()).uploads().isEmpty()) return
    host.lifecycleScope.launch {
      val rows = withContext(Dispatchers.IO) { runCatching { Prefs(context()).let { ServerApi(it.server, it.token).recent(limit = 300) } }.getOrNull() }
      if (rows != null && !isDestroyed) {
        serverRows = rows
        refreshLocal()
      }
    }
  }

  /** Once per watched folder: upload what is already there too, or only new recordings from now on? */
  private fun offerExisting() {
    val ctx = context()
    val prefs = Prefs(ctx)
    if (prefs.existingAsked) {
      startWatching()
      return
    }
    host.lifecycleScope.launch {
      val existing = withContext(Dispatchers.IO) { runCatching { Folder.listWatched(ctx, prefs) }.getOrNull() } ?: return@launch // no access yet
      val seen = prefs.seen()
      val unsent: List<FileEntry> = existing.filter { Selection.isAudio(it) && it.size >= Selection.MIN_BYTES && Selection.key(it) !in seen }
      if (isDestroyed) return@launch
      if (unsent.isEmpty()) {
        prefs.existingAsked = true
        startWatching()
        return@launch
      }
      showOptions(String.format(Locale.ROOT, s(SusStrings.MEET_EXISTING_TITLE), unsent.size) + "\n\n" + s(SusStrings.MEET_EXISTING_TEXT),
        intArrayOf(R.id.btn_done, R.id.btn_cancel), arrayOf(s(SusStrings.MEET_EXISTING_ALL), s(SusStrings.MEET_EXISTING_NEW)),
        intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_cloud_upload_24, R.drawable.baseline_mic_24)) { _, id ->
        if (id == R.id.btn_cancel) prefs.markSeen(unsent.map { Selection.key(it) })
        if (id == R.id.btn_done || id == R.id.btn_cancel) {
          prefs.existingAsked = true
          startWatching()
        }
        true
      }
    }
  }

  private fun startWatching() {
    val ctx = context()
    Monitor.start(ctx)
    Monitor.scanNow(ctx)
    refreshLocal()
  }

  private fun requeue() {
    val app = context().applicationContext
    host.lifecycleScope.launch(Dispatchers.IO) { runCatching { Monitor.requeueWaiting(app) } }
  }

  private fun versionName(ctx: Context): String = runCatching {
    val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    "${info.versionName} (${info.longVersionCode})"
  }.getOrDefault("")

  private fun networkName(m: NetworkMode) = s(when (m) {
    NetworkMode.WIFI -> SusStrings.NET_WIFI
    NetworkMode.MOBILE -> SusStrings.NET_MOBILE
    NetworkMode.ROAMING -> SusStrings.NET_ROAMING
  })

  private fun updateModeName(mode: String) = s(when (mode) {
    SusUpdater.MODE_WIFI -> SusStrings.UPDATE_MODE_WIFI
    SusUpdater.MODE_OFF -> SusStrings.UPDATE_MODE_OFF
    else -> SusStrings.UPDATE_MODE_ASK
  })

  private fun autoDownloadName(mode: Int) = s(when (mode) {
    TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_ALWAYS -> SusStrings.AUTO_DL_ALWAYS
    TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_WIFI -> SusStrings.AUTO_DL_WIFI
    TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER -> SusStrings.AUTO_DL_NEVER
    else -> SusStrings.AUTO_DL_DEFAULT
  })

  private fun limitName(limit: Int): String =
    if (limit == TdlibFilesManager.DOWNLOAD_LIMIT_NONE) s(SusStrings.NO_LIMIT) else TdlibFilesManager.getDownloadLimitString(limit)

  // ---- actions ----

  private val optionIds = intArrayOf(R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2,
    R.id.btn_suslikOption3, R.id.btn_suslikOption4, R.id.btn_suslikOption5)

  /** Telegram X's option sheet; [picked] gets the index of the chosen title. */
  private fun choose(titles: List<String>, picked: (Int) -> Unit) {
    val ids = optionIds.copyOf(titles.size)
    showOptions(ids, titles.toTypedArray()) { _, id ->
      val i = ids.indexOf(id)
      if (i >= 0) picked(i)
      true
    }
  }

  /** A red confirmation ("Sign out" / "Delete" + Cancel). */
  private fun confirm(question: String, action: String, icon: Int, then: () -> Unit) {
    showOptions(question, intArrayOf(R.id.btn_delete, R.id.btn_cancel), arrayOf(action, Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL), intArrayOf(icon, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_delete) then()
      true
    }
  }

  private fun open(intent: Intent) {
    val ctx = context()
    try {
      ctx.startActivity(intent)
    } catch (e: RuntimeException) {
      if (e !is ActivityNotFoundException && e !is SecurityException) throw e
      runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
    }
  }

  private val actions = SettingsActions(
    addPasskey = { SusPasskeys.register(this) { loadPasskeys() } },
    removePasskey = { k ->
      confirm(s(SusStrings.REMOVE_PASSKEY), Lang.getString(R.string.Delete), R.drawable.baseline_delete_24) {
        api("DELETE", "/api/v1/passkeys/" + Uri.encode(k.id)) { loadPasskeys() }
      }
    },
    signOutDevice = { d ->
      confirm(s(SusStrings.SIGN_OUT_DEVICE), s(SusStrings.SIGN_OUT), R.drawable.baseline_logout_24) {
        api("DELETE", "/api/v1/devices/" + d.id) { loadDevices() }
      }
    },
    setNotify = { SusNotifier.setEnabled(context(), it); refreshLocal() },
    setPreview = { SusNotifier.setPreviewEnabled(context(), it); refreshLocal() },
    setChatSounds = { if (it != tdlib.notifications().areInAppChatSoundsEnabled()) tdlib.notifications().toggleInAppChatSoundsEnabled(); refreshLocal() },
    setBackground = { SusNotifier.setKeepConnected(context(), it); refreshLocal() },
    openSound = {
      open(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context().packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, SusNotifier.CHANNEL_MESSAGES))
    },
    openSystem = { open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context().packageName)) },
    fixNotifications = {
      val ctx = context()
      when (SusNotifier.problem(ctx)) {
        NotifyHealth.Problem.NO_DELIVERY -> { SusNotifier.setKeepConnected(ctx, true); refreshLocal() }
        NotifyHealth.Problem.CHANNEL_BLOCKED -> open(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
          .putExtra(Settings.EXTRA_CHANNEL_ID, SusNotifier.CHANNEL_MESSAGES))
        else -> open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
      }
    },
    openAppearance = { navigateTo(SettingsThemeController(context(), tdlib)) },
    openInterface = {
      val c = SettingsThemeController(context(), tdlib)
      c.setArguments(SettingsThemeController.Args(SettingsThemeController.MODE_INTERFACE_OPTIONS))
      navigateTo(c)
    },
    chooseFolder = {
      runCatching { pickFolder?.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Recordings/Voice Recorder")) }
        .onFailure { UI.showToast(it.message, Toast.LENGTH_LONG) }
    },
    useDefaultFolder = {
      Prefs(context()).treeUri = null
      refreshLocal()
      if (SusUploads.isEnabled(context())) offerExisting()
    },
    grantAudio = { grantAudio() },
    pickNetwork = {
      val modes = NetworkMode.entries
      choose(modes.map(::networkName)) { i ->
        Prefs(context()).network = modes[i]
        refreshLocal()
        if (SusUploads.isEnabled(context())) requeue()
      }
    },
    setShrink = { Prefs(context()).shrink = it; refreshLocal() },
    setUploading = { on ->
      val ctx = context()
      SusUploads.setEnabled(ctx, on)
      refreshLocal()
      if (on) {
        val prefs = Prefs(ctx)
        if (prefs.treeUri == null && !Folder.canReadMedia(ctx)) grantAudio() else offerExisting()
      }
    },
    checkNow = {
      Monitor.scanNow(context())
      requeue()
      UI.showToast(s(SusStrings.MEET_CHECKING), Toast.LENGTH_SHORT)
    },
    openRecording = { id -> SusMeetings.open(context(), SusMeetings.SECTION_MEETINGS, "recording/$id") },
    clearCache = {
      confirm(s(SusStrings.STORAGE_CLEAR_CONFIRM), s(SusStrings.CLEAR_CACHE), R.drawable.baseline_delete_24) {
        api("POST", "local:clear-cache") {
          UI.showToast(s(SusStrings.CACHE_CLEARED), Toast.LENGTH_SHORT)
          ui = ui.copy(cacheSize = null)
          loadCacheSize()
        }
      }
    },
    pickAutoDownload = {
      val modes = intArrayOf(TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_ALWAYS, TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_WIFI, TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER)
      choose(modes.map(::autoDownloadName)) { i ->
        tdlib.files().setSuslikAutoDownload(modes[i], tdlib.files().suslikAutoDownloadLimit)
        refreshLocal()
      }
    },
    pickLimit = {
      val limits = intArrayOf(TdlibFilesManager.DOWNLOAD_LIMIT_5MB, TdlibFilesManager.DOWNLOAD_LIMIT_15MB, TdlibFilesManager.DOWNLOAD_LIMIT_50MB,
        TdlibFilesManager.DOWNLOAD_LIMIT_100MB, TdlibFilesManager.DOWNLOAD_LIMIT_500MB, TdlibFilesManager.DOWNLOAD_LIMIT_NONE)
      choose(limits.map(::limitName)) { i ->
        tdlib.files().setSuslikAutoDownload(tdlib.files().suslikAutoDownloadMode, limits[i])
        refreshLocal()
      }
    },
    checkUpdates = { SusUpdater.check(this, true) },
    pickUpdateMode = {
      val modes = listOf(SusUpdater.MODE_ASK, SusUpdater.MODE_WIFI, SusUpdater.MODE_OFF)
      choose(modes.map(::updateModeName)) { i ->
        SusUpdater.setMode(context(), modes[i])
        refreshLocal()
      }
    },
    signOut = { confirm(s(SusStrings.SIGN_OUT_CONFIRM), s(SusStrings.SIGN_OUT), R.drawable.baseline_logout_24) { tdlib.signOut() } },
  )

  private fun grantAudio() {
    askAudio?.launch(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
      else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
  }

  private fun onFolderChosen(uri: Uri) {
    val ctx = context()
    runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    val prefs = Prefs(ctx)
    prefs.treeUri = uri.toString()
    prefs.folderLabel = Folder.label(uri)
    refreshLocal()
    if (SusUploads.isEnabled(ctx)) offerExisting()
  }
}
