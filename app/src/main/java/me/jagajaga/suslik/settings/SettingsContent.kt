/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.jagajaga.meetingsync.UploadRow
import me.jagajaga.suslik.ui.SusStrings
import org.thunderdog.challegram.R

/** Telegram X's colours for the current theme (the host reads them from Theme; tests pass fixed ones). */
@Immutable
data class SettingsPalette(
  val background: Color, val filling: Color, val pressed: Color, val text: Color, val textLight: Color,
  val accent: Color, val negative: Color, val icon: Color, val separator: Color, val description: Color,
  val togglerOn: Color, val togglerOnTrack: Color, val togglerOff: Color, val togglerOffTrack: Color,
)

data class Entry(val id: String, val title: String, val subtitle: String, val current: Boolean = false)

data class NotifyUi(
  /** Why notifications can't arrive, as the row that fixes it; null when they can. */
  val problem: String? = null, val enabled: Boolean = true, val preview: Boolean = true, val chatSounds: Boolean = true,
  /** Google push works on this phone: the background connection is not needed (and not offered). */
  val googlePush: Boolean = false, val background: Boolean = false,
)

data class MeetingsUi(
  val folder: String, val needsPermission: Boolean, val usingDefault: Boolean, val network: String, val shrink: Boolean,
  /** This phone's recordings are watched and uploaded by Suslik (null: this build has no uploader). */
  val uploading: Boolean? = null,
  /** The separate Meeting Sync app is installed too. */
  val otherApp: Boolean = false,
  val rows: List<UploadRow> = emptyList(),
)

data class SettingsUi(
  /** Null while loading. */
  val account: String? = null,
  val server: String = "",
  val passkeys: List<Entry>? = null,
  val devices: List<Entry>? = null,
  val notify: NotifyUi = NotifyUi(),
  /** Null when this account has no meetings (not the owner). */
  val meetings: MeetingsUi? = null,
  val cacheSize: String? = null,
  val autoDownload: String = "",
  /** Null when auto-download is off. */
  val autoDownloadLimit: String? = null,
  val version: String = "",
  val updateMode: String = "",
)

class SettingsActions(
  val addPasskey: () -> Unit = {}, val removePasskey: (Entry) -> Unit = {}, val signOutDevice: (Entry) -> Unit = {},
  val setNotify: (Boolean) -> Unit = {}, val setPreview: (Boolean) -> Unit = {}, val setChatSounds: (Boolean) -> Unit = {},
  val setBackground: (Boolean) -> Unit = {}, val openSound: () -> Unit = {}, val openSystem: () -> Unit = {}, val fixNotifications: () -> Unit = {},
  val openAppearance: () -> Unit = {}, val openInterface: () -> Unit = {},
  val chooseFolder: () -> Unit = {}, val useDefaultFolder: () -> Unit = {}, val grantAudio: () -> Unit = {},
  val pickNetwork: () -> Unit = {}, val setShrink: (Boolean) -> Unit = {}, val setUploading: (Boolean) -> Unit = {},
  val checkNow: () -> Unit = {}, val openRecording: (String) -> Unit = {},
  val clearCache: () -> Unit = {}, val pickAutoDownload: () -> Unit = {}, val pickLimit: () -> Unit = {},
  val checkUpdates: () -> Unit = {}, val pickUpdateMode: () -> Unit = {}, val signOut: () -> Unit = {},
)

private fun s(id: Int) = SusStrings.get(id)

/** The one Settings page: account, notifications, chats, meetings, storage, updates, sign-out. */
@Composable
fun SettingsContent(ui: SettingsUi, a: SettingsActions, p: SettingsPalette, list: LazyListState = rememberLazyListState()) {
  LazyColumn(Modifier.fillMaxSize().background(p.background), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
    section(p, s(SusStrings.ACCOUNT)) {
      Setting(p, R.drawable.baseline_account_circle_24, s(SusStrings.USERNAME), ui.account ?: s(SusStrings.LOADING))
      Separator(p)
      Setting(p, R.drawable.baseline_storage_24, s(SusStrings.SERVER_LABEL), ui.server)
    }

    section(p, s(SusStrings.PASSKEYS), if (ui.passkeys?.isEmpty() == true) s(SusStrings.NO_PASSKEYS) else null) {
      ui.passkeys.orEmpty().forEach { k ->
        Setting(p, R.drawable.baseline_vpn_key_24, k.title, k.subtitle, onClick = { a.removePasskey(k) })
        Separator(p)
      }
      Setting(p, R.drawable.baseline_add_24, s(SusStrings.ADD_PASSKEY), color = p.accent, onClick = a.addPasskey)
    }

    ui.devices?.takeIf { it.isNotEmpty() }?.let { devices ->
      section(p, s(SusStrings.DEVICES)) {
        devices.forEachIndexed { i, d ->
          if (i > 0) Separator(p)
          Setting(p, R.drawable.baseline_devices_other_24, d.title, d.subtitle, onClick = if (d.current) null else ({ a.signOutDevice(d) }))
        }
      }
    }

    val n = ui.notify
    section(p, s(SusStrings.NOTIFICATIONS)) {
      if (n.problem != null) {
        Setting(p, R.drawable.baseline_error_24, n.problem, color = p.negative, onClick = a.fixNotifications)
        Separator(p)
      }
      Toggle(p, R.drawable.baseline_notifications_24, s(SusStrings.NOTIFY_ENABLED), n.enabled, a.setNotify)
      Separator(p)
      Toggle(p, R.drawable.baseline_visibility_24, s(SusStrings.NOTIFY_PREVIEW), n.preview, a.setPreview)
      Separator(p)
      Toggle(p, R.drawable.baseline_volume_up_24, s(SusStrings.NOTIFY_IN_CHAT), n.chatSounds, a.setChatSounds)
      Separator(p)
      if (n.googlePush) {
        Setting(p, R.drawable.baseline_flash_on_24, s(SusStrings.NOTIFY_PUSH), s(SusStrings.NOTIFY_PUSH_VALUE))
      } else {
        Toggle(p, R.drawable.baseline_sync_24, s(SusStrings.NOTIFY_BACKGROUND), n.background, a.setBackground)
      }
      Separator(p)
      Setting(p, R.drawable.baseline_music_note_24, s(SusStrings.NOTIFY_SOUND_STYLE), onClick = a.openSound)
      Separator(p)
      Setting(p, R.drawable.baseline_settings_24, s(SusStrings.NOTIFY_SYSTEM), onClick = a.openSystem)
    }
    item { Description(p, s(if (n.googlePush) SusStrings.NOTIFY_PUSH_HINT else SusStrings.NOTIFY_BACKGROUND_HINT)) }

    section(p, s(SusStrings.CHATS_APPEARANCE)) {
      Setting(p, R.drawable.baseline_palette_24, s(SusStrings.APPEARANCE), onClick = a.openAppearance)
      Separator(p)
      Setting(p, R.drawable.baseline_extension_24, s(SusStrings.INTERFACE), onClick = a.openInterface)
    }

    ui.meetings?.let { m -> meetings(p, m, a) }

    section(p, s(SusStrings.STORAGE)) {
      Setting(p, R.drawable.baseline_data_usage_24, s(SusStrings.STORAGE_USED), ui.cacheSize ?: s(SusStrings.LOADING))
      Separator(p)
      Setting(p, R.drawable.baseline_delete_24, s(SusStrings.CLEAR_CACHE), color = p.negative, onClick = a.clearCache)
      Separator(p)
      Setting(p, R.drawable.baseline_file_download_24, s(SusStrings.AUTO_DOWNLOAD), ui.autoDownload, onClick = a.pickAutoDownload)
      ui.autoDownloadLimit?.let {
        Separator(p)
        Setting(p, R.drawable.baseline_tune_24, s(SusStrings.AUTO_DL_LIMIT), it, onClick = a.pickLimit)
      }
    }
    item { Description(p, s(SusStrings.AUTO_DL_HINT)) }

    section(p, s(SusStrings.UPDATES)) {
      Setting(p, R.drawable.baseline_info_24, s(SusStrings.VERSION), ui.version)
      Separator(p)
      Setting(p, R.drawable.baseline_system_update_24, s(SusStrings.CHECK_UPDATES), onClick = a.checkUpdates)
      Separator(p)
      Setting(p, R.drawable.baseline_update_24, s(SusStrings.UPDATE_MODE), ui.updateMode, onClick = a.pickUpdateMode)
    }
    item { Description(p, s(SusStrings.UPDATE_MODE_HINT)) }

    item { Spacer(Modifier.height(16.dp)) }
    block(p) {
      Setting(p, R.drawable.baseline_logout_24, s(SusStrings.SIGN_OUT), color = p.negative, onClick = a.signOut)
    }
    item { Description(p, "Суслик is based on Telegram X (GNU GPL v3). It talks only to your own server.") }
  }
}

private fun LazyListScope.meetings(p: SettingsPalette, m: MeetingsUi, a: SettingsActions) {
  section(p, s(SusStrings.MEETINGS)) {
    if (m.uploading != null) {
      Toggle(p, R.drawable.baseline_cloud_upload_24, s(SusStrings.MEET_UPLOAD), m.uploading, a.setUploading)
      Separator(p)
    }
    if (m.needsPermission) {
      Setting(p, R.drawable.baseline_error_24, s(SusStrings.MEET_ALLOW_AUDIO), color = p.negative, onClick = a.grantAudio)
      Separator(p)
    }
    Setting(p, R.drawable.baseline_folder_24, s(SusStrings.MEET_FOLDER), m.folder, onClick = a.chooseFolder)
    if (!m.usingDefault) {
      Separator(p)
      Setting(p, R.drawable.baseline_mic_24, s(SusStrings.MEET_USE_DEFAULT), onClick = a.useDefaultFolder)
    }
    Separator(p)
    Setting(p, R.drawable.baseline_wifi_24, s(SusStrings.MEET_NETWORK), m.network, onClick = a.pickNetwork)
    Separator(p)
    Toggle(p, R.drawable.baseline_compress_24, s(SusStrings.MEET_SHRINK), m.shrink, a.setShrink,
      subtitle = s(if (m.shrink) SusStrings.MEET_SHRINK_ON else SusStrings.MEET_SHRINK_OFF))
    if (m.uploading == true) {
      Separator(p)
      Setting(p, R.drawable.baseline_refresh_24, s(SusStrings.MEET_CHECK_NOW), onClick = a.checkNow)
    }
  }
  if (m.uploading != null) item { Description(p, s(if (m.otherApp) SusStrings.MEET_OTHER_APP else SusStrings.MEET_UPLOAD_HINT)) }
  if (m.uploading == true || m.rows.isNotEmpty()) {
    section(p, s(SusStrings.MEET_SENT)) {
      if (m.rows.isEmpty()) {
        Setting(p, null, s(SusStrings.MEET_NOTHING_SENT), color = p.textLight)
      }
      m.rows.forEachIndexed { i, r ->
        if (i > 0) Separator(p)
        Upload(p, r, a.openRecording)
      }
    }
  }
}

private fun LazyListScope.section(p: SettingsPalette, title: String, description: String? = null, content: @Composable () -> Unit) {
  item(key = "h:$title") { Header(p, title) }
  block(p, title, content)
  if (description != null) item { Description(p, description) }
}

private fun LazyListScope.block(p: SettingsPalette, key: String = "sign-out", content: @Composable () -> Unit) {
  item(key = "b:$key") {
    Column(Modifier.fillMaxWidth().background(p.filling)) { content() }
  }
}

@Composable
private fun Header(p: SettingsPalette, title: String) {
  Text(title, color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium,
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
private fun Description(p: SettingsPalette, text: String) {
  Text(text, color = p.description, fontSize = 14.sp, lineHeight = 19.sp,
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp))
}

@Composable
private fun Separator(p: SettingsPalette) {
  Box(Modifier.fillMaxWidth().padding(start = 72.dp).height(0.5.dp).background(p.separator))
}

@Composable
private fun RowShell(p: SettingsPalette, @DrawableRes icon: Int?, onClick: (() -> Unit)?, modifier: Modifier = Modifier, two: Boolean,
                     tint: Color = p.icon, trailing: (@Composable () -> Unit)? = null, body: @Composable () -> Unit) {
  Row(modifier.fillMaxWidth().heightIn(min = if (two) 64.dp else 56.dp)
    .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    .padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterStart) {
      if (icon != null) Icon(painterResource(icon), null, tint = tint, modifier = Modifier.padding(start = 18.dp).size(24.dp))
    }
    Column(Modifier.weight(1f).padding(vertical = 10.dp)) { body() }
    if (trailing != null) {
      Spacer(Modifier.width(16.dp))
      trailing()
    }
  }
}

@Composable
private fun Setting(p: SettingsPalette, @DrawableRes icon: Int?, title: String, value: String? = null, color: Color = p.text, onClick: (() -> Unit)? = null) {
  RowShell(p, icon, onClick, two = !value.isNullOrEmpty(), tint = if (color == p.negative) p.negative else p.icon) {
    Text(title, color = color, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (!value.isNullOrEmpty()) Text(value, color = p.textLight, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(top = 2.dp))
  }
}

@Composable
private fun Toggle(p: SettingsPalette, @DrawableRes icon: Int?, title: String, on: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null) {
  RowShell(p, icon, { onChange(!on) },
    Modifier.semantics { role = Role.Switch; stateDescription = if (on) "on" else "off" },
    two = subtitle != null, trailing = { Toggler(p, on) }) {
    Text(title, color = p.text, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (subtitle != null) Text(subtitle, color = p.textLight, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp))
  }
}

/** Telegram X's toggler: a thin track with a round knob that slides over it. */
@Composable
private fun Toggler(p: SettingsPalette, on: Boolean) {
  val f by animateFloatAsState(if (on) 1f else 0f, label = "toggler")
  Canvas(Modifier.size(width = 36.dp, height = 22.dp)) {
    val trackH = 14.dp.toPx()
    val r = size.height / 2f
    drawRoundRect(lerp(p.togglerOffTrack, p.togglerOnTrack, f), topLeft = Offset(2.dp.toPx(), (size.height - trackH) / 2f),
      size = Size(size.width - 4.dp.toPx(), trackH), cornerRadius = CornerRadius(trackH / 2f))
    drawCircle(lerp(p.togglerOff, p.togglerOn, f), radius = r - 1.dp.toPx(), center = Offset(r + (size.width - 2 * r) * f, r))
  }
}

@Composable
private fun Upload(p: SettingsPalette, r: UploadRow, open: (String) -> Unit) {
  val id = r.recordingId
  val color = when (r.tone) {
    UploadRow.Tone.Problem -> p.negative
    UploadRow.Tone.Done -> p.accent
    else -> p.textLight
  }
  RowShell(p, when (r.tone) {
    UploadRow.Tone.Done -> R.drawable.baseline_check_circle_24
    UploadRow.Tone.Problem -> R.drawable.baseline_error_24
    UploadRow.Tone.Working -> R.drawable.baseline_cloud_upload_24
    UploadRow.Tone.Neutral -> R.drawable.baseline_cloud_done_24
  }, if (id != null) ({ open(id) }) else null, two = true, tint = if (r.tone == UploadRow.Tone.Neutral || r.tone == UploadRow.Tone.Working) p.icon else color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(r.name, color = p.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
      Spacer(Modifier.width(8.dp))
      Text(android.text.format.DateFormat.format("d MMM HH:mm", r.time).toString(), color = p.textLight, fontSize = 12.sp, maxLines = 1)
    }
    Text(r.text, color = color, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    r.progress?.let { f ->
      LinearProgressIndicator(progress = { f }, modifier = Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp),
        color = p.togglerOn, trackColor = p.separator, strokeCap = androidx.compose.ui.graphics.StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {})
    }
  }
}

