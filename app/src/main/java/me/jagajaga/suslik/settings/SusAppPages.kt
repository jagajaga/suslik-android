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
 * Version, check now, the new version's download (Telegram X's file row: arrow, progress arc with a cross, retry,
 * install; "12.3 of 29.2 MB · 1.2 MB/s · 15 s left"), and what happens by itself.
 */
// feature: updates
class SusUpdatesController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikUpdates
  override fun getName(): CharSequence = str(SusStrings.UPDATES)

  private var shownState = -1
  private var row: InlineResultCommon? = null
  private var rowCode = 0L
  private val onChange = Runnable { onUpdateChanged() }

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
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikUpdateVersion, R.drawable.baseline_info_24, str(SusStrings.VERSION), false))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdateCheck, R.drawable.baseline_system_update_24,
      if (state == SusUpdater.CHECKING) tr("Checking for updates…", "Проверяю обновления…") else str(SusStrings.CHECK_UPDATES), false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    val update = if (hasRow(state)) updateRow() else null
    if (update != null) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("New version", "Новая версия"), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_CUSTOM_INLINE, R.id.btn_suslikUpdateRow).setData(update))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, when (state) {
        SusUpdater.DOWNLOADING -> tr("You can leave this screen: the download goes on, with its progress in the notifications. The file is checked before it is installed.",
          "Можно уйти с этого экрана: загрузка продолжится, её ход виден в уведомлениях. Перед установкой файл проверяется.")
        SusUpdater.FAILED -> tr("Retrying continues from where the download stopped.", "Повтор продолжит загрузку с того места, где она остановилась.")
        SusUpdater.READY -> tr("The file's size and checksum match the published version.", "Размер и контрольная сумма файла совпадают с опубликованной версией.")
        else -> tr("Tap to download. You can leave this screen while it downloads.", "Нажмите, чтобы скачать. Во время загрузки можно уйти с этого экрана.")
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
  }

  /** A new state rebuilds the rows (header, hint); progress only redraws the file row. */
  private fun onUpdateChanged() {
    if (!ready) return
    if (SusUpdater.state() != shownState) rebuild() else row?.let { fill(it) }
  }

  override fun onReady() {
    SusUpdater.addListener(onChange)
    if (SusUpdater.state() != shownState) rebuild()
  }

  override fun destroy() {
    super.destroy()
    SusUpdater.removeListener(onChange)
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.id == R.id.btn_suslikUpdateVersion) {
      val c = context()
      view.setData(runCatching { c.packageManager.getPackageInfo(c.packageName, 0).let { "${it.versionName} (${it.longVersionCode})" } }.getOrDefault(""))
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikUpdateCheck -> SusUpdater.check(this, true)
      R.id.btn_suslikUpdateRow -> SusUpdater.act(context())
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
