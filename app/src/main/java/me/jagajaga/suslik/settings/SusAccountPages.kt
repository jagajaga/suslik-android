/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.net.Uri
import android.view.View
import me.jagajaga.suslik.ui.SusPasskeys
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun date(unixSeconds: Long): String = if (unixSeconds <= 0) "" else
  DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(Date(unixSeconds * 1000L))

private fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }

// feature: auth.passkeys
class SusPasskeysController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikPasskeys
  override fun getName(): CharSequence = str(SusStrings.PASSKEYS)

  private var keys: List<JSONObject> = emptyList()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    keys.forEach { k ->
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikPasskeyEntry, R.drawable.baseline_vpn_key_24, k.optString("name", "Passkey"), false)
        .setStringValue(str(SusStrings.ADDED) + date(k.optLong("created_at"))).setData(k.optString("id")))
      add(ListItem(ListItem.TYPE_SEPARATOR))
    }
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikPasskeyAdd, R.drawable.baseline_add_24, str(SusStrings.ADD_PASSKEY), false).setTextColorId(ColorId.textNeutral))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    if (keys.isEmpty()) add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.NO_PASSKEYS), false))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setData(item.stringValue)
  }

  override fun onReady() = load()

  private fun load() = api("GET", "/api/v1/passkeys") { j -> keys = j.optJSONArray("passkeys").objects(); rebuild() }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikPasskeyAdd -> SusPasskeys.register(this) { load() }
      R.id.btn_suslikPasskeyEntry -> {
        val id = (v.tag as? ListItem)?.data as? String ?: return
        confirm(str(SusStrings.REMOVE_PASSKEY), Lang.getString(R.string.Delete), R.drawable.baseline_delete_24) {
          api("DELETE", "/api/v1/passkeys/" + Uri.encode(id)) { load() }
        }
      }
    }
  }
}

// feature: settings.devices
class SusDevicesController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikDevices
  override fun getName(): CharSequence = str(SusStrings.DEVICES_SHORT)

  private var devices: List<JSONObject> = emptyList()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    devices.forEachIndexed { i, d ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val current = d.optBoolean("current")
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikDeviceEntry, R.drawable.baseline_devices_other_24, d.optString("name", "Android"), false)
        .setStringValue(if (current) str(SusStrings.THIS_DEVICE) else str(SusStrings.LAST_SEEN) + date(d.optLong("last_seen_at")))
        .setLongId(if (current) -1 else d.optLong("id")))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setData(item.stringValue)
  }

  override fun onReady() = load()

  private fun load() = api("GET", "/api/v1/devices") { j -> devices = j.optJSONArray("devices").objects(); rebuild() }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikDeviceEntry) return
    val id = (v.tag as? ListItem)?.longId ?: return
    if (id <= 0) return
    confirm(str(SusStrings.SIGN_OUT_DEVICE), str(SusStrings.SIGN_OUT), R.drawable.baseline_logout_24) {
      api("DELETE", "/api/v1/devices/$id") { load() }
    }
  }
}
