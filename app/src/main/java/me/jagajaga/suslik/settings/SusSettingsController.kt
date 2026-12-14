/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import me.jagajaga.meetingsync.NetworkMode
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.suslik.core.NotifyHealth
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.meetings.SusUploads
import me.jagajaga.suslik.notify.SusNotifier
import me.jagajaga.suslik.notify.SusPush
import me.jagajaga.suslik.ui.SusStrings
import me.jagajaga.suslik.ui.SusUpdater
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.loader.ImageFile
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.ThemeManager
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingsThemeController
import org.thunderdog.challegram.widget.BetterChatView
import java.util.Locale

/**
 * Suslik's Settings root (design 14): the account, then one row per page. Everything is Telegram X's own
 * list screen; Appearance and Interface are Telegram X's own pages.
 */
// feature: settings
class SusSettingsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), Menu, MoreDelegate {
  override fun getId(): Int = R.id.controller_suslikSettings
  override fun getName(): CharSequence = str(SusStrings.SETTINGS)
  override fun getMenuId(): Int = R.id.menu_more

  private var account = ""
  private var server = ""
  private var passkeys = -1
  private var devices = -1
  private var cacheBytes = -1L
  private var hasUpdate: Boolean? = null
  /** The server has an update waiting (Settings ▸ Updates says so too): the row never says "up to date" then. */
  private var serverUpdate = false
  /** This phone far behind, as the server judges it (its own entry in GET /api/v1/updates' devices); null: not. */
  private var selfBehind: me.jagajaga.suslik.core.DeviceUpdates.Device? = null
  private val onUpdate = Runnable { refresh(R.id.btn_suslikUpdates) }
  private var owner = false
  private var secureWaiting = 0
  /** Settings ▸ Connections: the server has the connector (owner only; a 501 or 403 hides the row). */
  private var connections = false
  private var hasBackups = false

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_CHAT_BETTER, R.id.btn_suslikProfile))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(row(R.id.btn_suslikPasskeys, R.drawable.baseline_vpn_key_24, str(SusStrings.PASSKEYS)))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(row(R.id.btn_suslikDevices, R.drawable.baseline_devices_other_24, str(SusStrings.DEVICES_SHORT)))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(row(R.id.btn_suslikNotifications, R.drawable.baseline_notifications_24, str(SusStrings.NOTIFICATIONS)))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    // feature: settings.appearance
    add(row(R.id.btn_suslikThemes, R.drawable.baseline_palette_24, str(SusStrings.THEMES_AND_CHATS)))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikInterfaceOptions, R.drawable.baseline_settings_24, str(SusStrings.INTERFACE), false))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(row(R.id.btn_suslikReadAloud, R.drawable.baseline_volume_up_24, SusReadAloudController.title()))
    if (owner) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(row(R.id.btn_suslikMeetingSettings, R.drawable.baseline_graphic_eq_24, str(SusStrings.MEETINGS)))
      if (connections) {
        // feature: connect.list
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(row(R.id.btn_suslikConnections, R.drawable.baseline_link_24, me.jagajaga.suslik.connect.SusConnectionsController.title()))
      }
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(row(R.id.btn_suslikSecure, R.drawable.baseline_security_24, me.jagajaga.suslik.secure.SusSecretsController.title()))
      // feature: circles.edit
      // Settings ▸ Circles, only on a server with circles (GET /api/v1/circles/state answers; its title is the server's)
      me.jagajaga.suslik.circles.SusCirclesStore.circlesTitle(context())?.takeIf { me.jagajaga.suslik.circles.SusCirclesStore.present(context()) }?.let { t ->
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(row(R.id.btn_suslikCirclesSettings, R.drawable.baseline_group_24, t))
      }
      // feature: peers.pair
      // Settings ▸ Connected Susliks, only on a server with federation (GET /api/v1/peers answers)
      if (me.jagajaga.suslik.circles.SusPeersStore.present(context())) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(row(R.id.btn_suslikPeersSettings, R.drawable.baseline_forum_24, me.jagajaga.suslik.ui.SusStrings.get(me.jagajaga.suslik.ui.SusStrings.PEERS_TITLE)))
      }
      // feature: settings.backups
      // only on a server that sends a backup summary
      if (connections && me.jagajaga.suslik.connect.SusConnect.overview?.backup != null) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(row(R.id.btn_suslikBackups, R.drawable.baseline_cloud_done_24, SusBackupsController.TITLE))
      }
    }
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(row(R.id.btn_suslikStoragePage, R.drawable.baseline_data_usage_24, str(SusStrings.STORAGE)))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(row(R.id.btn_suslikUpdates, R.drawable.baseline_file_download_24, str(SusStrings.UPDATES)))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikLogout, R.drawable.baseline_logout_24, signOutLabel(), false).setTextColorId(ColorId.textNegative))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  private fun row(id: Int, icon: Int, title: String) = ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false)

  override fun bindChat(item: ListItem, view: BetterChatView) {
    val me = tdlib.myUser()
    val photo = me?.profilePhoto?.small
    val placeholder: AvatarPlaceholder.Metadata = if (me != null) tdlib.cache().userPlaceholderMetadata(me, false)
      else AvatarPlaceholder.Metadata(tdlib.accentColor(5))
    view.setAvatar(if (photo != null) ImageFile(tdlib, photo) else null, placeholder)
    view.setTitle(account.ifEmpty { str(SusStrings.LOADING) })
    view.setSubtitle(listOf(host(server), str(SusStrings.SIGNED_IN)).filter { it.isNotEmpty() }.joinToString(" · "))
    view.setTime(null)
  }

  private fun host(url: String) = if (SusDemo.isActive) SusDemo.HOST else url.substringAfter("://").substringBefore('/')

  /** Coloured icon tiles of the liquid look (design/mockups/liquid/settings-*.png); 0 = Telegram X's grey icon. */
  private fun iconTile(id: Int): Int = when (id) {
    R.id.btn_suslikPasskeys -> 0xFFF5A33A.toInt()
    R.id.btn_suslikDevices -> 0xFF4CAF50.toInt()
    R.id.btn_suslikNotifications -> 0xFFE5484D.toInt()
    R.id.btn_suslikThemes, R.id.btn_suslikUpdates -> 0xFF3390EC.toInt()
    R.id.btn_suslikInterfaceOptions -> 0xFF8E99A4.toInt()
    R.id.btn_suslikMeetingSettings -> 0xFF8B6CE0.toInt()
    R.id.btn_suslikSecure -> 0xFF5B6CD8.toInt()
    R.id.btn_suslikConnections -> 0xFF22B3A0.toInt()
    R.id.btn_suslikBackups -> 0xFF3390EC.toInt()
    R.id.btn_suslikStoragePage -> 0xFF22B3A0.toInt()
    R.id.btn_suslikReadAloud -> 0xFFFF8A3D.toInt()
    R.id.btn_suslikLogout -> 0xFFE5484D.toInt()
    else -> 0
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(iconTile(item.id))
    val ctx = context()
    when (item.id) {
      R.id.btn_suslikPasskeys -> view.setData(when {
        passkeys < 0 -> str(SusStrings.LOADING)
        passkeys == 0 -> str(SusStrings.NO_PASSKEYS_SHORT)
        passkeys == 1 -> str(SusStrings.ONE_PASSKEY)
        else -> String.format(Locale.ROOT, str(SusStrings.COUNT_PASSKEYS), passkeys)
      })
      R.id.btn_suslikReadAloud -> view.setData(SusReadAloudController.summary(ctx))
      R.id.btn_suslikDevices -> view.setData(if (devices < 0) str(SusStrings.LOADING) else String.format(Locale.ROOT, str(SusStrings.COUNT_DEVICES), devices))
      R.id.btn_suslikNotifications -> view.setData(str(when {
        SusNotifier.problem(ctx) == NotifyHealth.Problem.BLOCKED -> SusStrings.NOTIFY_BLOCKED
        SusNotifier.problem(ctx) == NotifyHealth.Problem.CHANNEL_BLOCKED -> SusStrings.NOTIFY_CHANNEL_BLOCKED
        SusNotifier.problem(ctx) == NotifyHealth.Problem.NO_DELIVERY -> SusStrings.NOTIFY_NO_DELIVERY
        !SusNotifier.isEnabled(ctx) -> SusStrings.NOTIFY_SUMMARY_OFF
        SusPush.isActive(ctx) || SusDemo.isActive -> SusStrings.NOTIFY_SUMMARY_PUSH
        else -> SusStrings.NOTIFY_SUMMARY_CONN
      }))
      R.id.btn_suslikThemes -> view.setData(ThemeManager.instance().currentThemeId().let { id ->
        if (ThemeManager.isCustomTheme(id)) "" else Lang.getString(ThemeManager.getBuiltinThemeName(id))
      })
      R.id.btn_suslikMeetingSettings -> view.setData(if (!SusUploads.isEnabled(ctx)) str(SusStrings.MEET_SUMMARY_OFF) else
        String.format(str(SusStrings.MEET_SUMMARY_ON), str(when (Prefs(ctx).network) {
          NetworkMode.WIFI -> SusStrings.NET_SHORT_WIFI
          NetworkMode.MOBILE -> SusStrings.NET_SHORT_MOBILE
          NetworkMode.ROAMING -> SusStrings.NET_SHORT_ANY
        })))
      R.id.btn_suslikSecure -> view.setData(when {
        secureWaiting > 0 -> String.format(Locale.ROOT, "%d waiting", secureWaiting)
        // a server set up from the setup page keeps only API keys there
        !me.jagajaga.suslik.core.Secrets.shows(me.jagajaga.suslik.secure.SusSecrets.overview, "google") -> "API keys"
        else -> "API keys and sign-ins"
      })
      R.id.btn_suslikConnections -> view.setData(me.jagajaga.suslik.connect.SusConnect.summary(me.jagajaga.suslik.connect.SusConnect.overview))
      R.id.btn_suslikBackups -> view.setData(SusBackupsController.summary(me.jagajaga.suslik.connect.SusConnect.overview?.backup))
      R.id.btn_suslikStoragePage -> view.setData(if (cacheBytes < 0) str(SusStrings.LOADING) else String.format(str(SusStrings.STORAGE_USED_VALUE), formatSize(cacheBytes)))
      R.id.btn_suslikUpdates -> SusUpdater.summary()?.let { view.setData(it); view.setDataColorId(0) } ?: run {
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty().substringBefore('-') }.getOrDefault("")
        // the app's own check, and the server's: one row, never "up to date" while the Updates page offers one
        // this phone far behind: said here too, in the warning colour; its page says it first and installs it
        val behind = selfBehind
        view.setDataColorId(if (behind != null) ColorId.textNegative else 0)
        view.setData(if (behind != null) "Version $version · " + me.jagajaga.suslik.core.DeviceUpdates.stateLine(behind)
          else if (serverUpdate && hasUpdate != true) "Version $version · server update available"
          else String.format(str(when (hasUpdate) {
            true -> SusStrings.VERSION_UPDATE
            false -> SusStrings.VERSION_UP_TO_DATE
            null -> SusStrings.VERSION_PLAIN
          }), version))
      }
    }
  }

  override fun onReady() {
    tdlib.client().send(SusFunctions.GetServerUrl()) { r ->
      if (r is TdApi.Text) UI.post { server = r.text; if (ready) adapter.notifyItemChanged(0) }
    }
    api("GET", "/api/v1/me") { j ->
      account = j.optString("account").ifEmpty { j.optJSONObject("owner")?.optString("name").orEmpty() }
      val wasOwner = owner
      owner = j.optJSONObject("user")?.optLong("id") == 1L
      if (owner != wasOwner) { rebuild(); if (owner) reload() } else adapter.notifyItemChanged(0)
    }
    reload()
    SusUpdater.peek(tdlib, context()) { hasUpdate = it; refresh(R.id.btn_suslikUpdates) }
    SusUpdater.addListener(onUpdate)
  }

  override fun destroy() {
    super.destroy()
    SusUpdater.removeListener(onUpdate)
  }

  private fun reload() {
    if (owner) me.jagajaga.suslik.ui.SusApi.callCoded("GET", me.jagajaga.suslik.core.Updates.PATH, null) { text, _ ->
      val u = text?.let { runCatching { me.jagajaga.suslik.core.Updates.parse(it) }.getOrNull() }
      UI.post { if (!isDestroyed) { serverUpdate = u?.state() == me.jagajaga.suslik.core.Updates.State.UPDATE_AVAILABLE
        selfBehind = me.jagajaga.suslik.core.DeviceUpdates.selfWarning(u?.devices); refresh(R.id.btn_suslikUpdates) } }
    }
    api("GET", "/api/v1/passkeys") { j -> passkeys = j.optJSONArray("passkeys")?.length() ?: 0; refresh(R.id.btn_suslikPasskeys) }
    SusTelegramMirror.load(context(), tdlib, null) // so Interface → Chats knows whether to offer the Telegram copy
    api("GET", "/api/v1/devices") { j -> devices = j.optJSONArray("devices")?.length() ?: 0; refresh(R.id.btn_suslikDevices) }
    // feature: circles.edit
    if (owner) me.jagajaga.suslik.circles.SusCirclesStore.probe(context()) { changed -> if (changed && !isDestroyed) UI.post { rebuild() } }
    // feature: peers.pair
    if (owner) me.jagajaga.suslik.circles.SusPeersStore.probe(context()) { changed -> if (changed && !isDestroyed) UI.post { rebuild() } }
    if (owner) me.jagajaga.suslik.secure.SusSecrets.loadSelfadmin(null) { j ->
      if (isDestroyed || j == null) return@loadSelfadmin
      secureWaiting = j.optJSONArray("pending")?.length() ?: 0
      refresh(R.id.btn_suslikSecure)
    }
    if (owner) {
      val ctx = context()
      if (!connections && me.jagajaga.suslik.connect.SusConnect.isAvailable(ctx)) { connections = true; rebuild() }
      me.jagajaga.suslik.connect.SusConnect.load(ctx) { _, _ ->
        if (isDestroyed) return@load
        val now = me.jagajaga.suslik.connect.SusConnect.isAvailable(ctx)
        val backups = me.jagajaga.suslik.connect.SusConnect.overview?.backup != null
        if (now != connections || backups != hasBackups) { connections = now; hasBackups = backups; rebuild() } else refresh(R.id.btn_suslikConnections, R.id.btn_suslikBackups)
      }
    }
    api("GET", "local:cache-size") { j -> cacheBytes = if (SusDemo.isActive) SusDemo.CACHE_BYTES else j.optLong("bytes"); refresh(R.id.btn_suslikStoragePage) }
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) {
      reload()
      refresh(R.id.btn_suslikNotifications, R.id.btn_suslikThemes, R.id.btn_suslikMeetingSettings, R.id.btn_suslikReadAloud)
      (context() as? org.thunderdog.challegram.MainActivity)?.suslikUpdateBadge()
    }
    focusedOnce = true
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikPasskeys -> navigateTo(SusPasskeysController(context(), tdlib))
      R.id.btn_suslikDevices -> navigateTo(SusDevicesController(context(), tdlib))
      R.id.btn_suslikNotifications -> if (!fixNotifications()) navigateTo(SusNotificationsController(context(), tdlib))
      R.id.btn_suslikThemes -> navigateTo(SettingsThemeController(context(), tdlib))
      R.id.btn_suslikInterfaceOptions -> navigateTo(SettingsThemeController(context(), tdlib).apply {
        setArguments(SettingsThemeController.Args(SettingsThemeController.MODE_INTERFACE_OPTIONS))
      })
      R.id.btn_suslikMeetingSettings -> navigateTo(SusMeetingSettingsController(context(), tdlib))
      R.id.btn_suslikSecure -> navigateTo(me.jagajaga.suslik.secure.SusSecretsController(context(), tdlib))
      R.id.btn_suslikCirclesSettings -> navigateTo(me.jagajaga.suslik.circles.SusCirclesController(context(), tdlib))
      R.id.btn_suslikPeersSettings -> navigateTo(me.jagajaga.suslik.circles.SusPeersController(context(), tdlib))
      R.id.btn_suslikBackups -> navigateTo(SusBackupsController(context(), tdlib))
      R.id.btn_suslikConnections -> navigateTo(me.jagajaga.suslik.connect.SusConnectionsController(context(), tdlib))
      R.id.btn_suslikReadAloud -> navigateTo(SusReadAloudController(context(), tdlib))
      R.id.btn_suslikStoragePage -> navigateTo(SusStorageController(context(), tdlib))
      R.id.btn_suslikUpdates -> navigateTo(SusUpdatesController(context(), tdlib))
      R.id.btn_suslikLogout -> signOut()
    }
  }

  /** When notifications can't arrive, tapping the row that says so fixes it. */
  private fun fixNotifications(): Boolean {
    val ctx = context()
    when (SusNotifier.problem(ctx)) {
      NotifyHealth.Problem.NONE -> return false
      NotifyHealth.Problem.NO_DELIVERY -> {
        SusNotifier.setKeepConnected(ctx, true)
        refresh(R.id.btn_suslikNotifications)
        (ctx as? org.thunderdog.challegram.MainActivity)?.suslikUpdateBadge()
      }
      NotifyHealth.Problem.CHANNEL_BLOCKED -> openSystem(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, SusNotifier.CHANNEL_MESSAGES))
      NotifyHealth.Problem.BLOCKED -> openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }
    return true
  }

  // feature: auth.sign_in
  /** "Leave the demo" in the offline demo (as on the Mac and iPhone), "Sign out" otherwise. */
  private fun signOutLabel() = str(if (SusDemo.isActive) SusStrings.LEAVE_DEMO else SusStrings.SIGN_OUT)

  /** The demo has no account to sign out of: straight back to the sign-in, nothing to confirm. */
  private fun signOut() {
    if (SusDemo.isActive) { tdlib.signOut(); return }
    confirm(str(SusStrings.SIGN_OUT_CONFIRM), str(SusStrings.SIGN_OUT), R.drawable.baseline_logout_24) { tdlib.signOut() }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_more) header.addMoreButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_more) {
      showMore(intArrayOf(R.id.btn_suslikUpdates, R.id.btn_suslikLogout), arrayOf(str(SusStrings.CHECK_UPDATES), signOutLabel()), 0)
    }
  }

  override fun onMoreItemPressed(id: Int) {
    when (id) {
      R.id.btn_suslikUpdates -> SusUpdater.check(this, true)
      R.id.btn_suslikLogout -> signOut()
    }
  }
}

internal fun formatSize(bytes: Long): String = when {
  bytes >= 1_000_000_000L -> String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
  else -> String.format(Locale.ROOT, "%.1f MB", bytes / 1e6)
}
