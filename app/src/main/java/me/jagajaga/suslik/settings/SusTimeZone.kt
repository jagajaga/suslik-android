/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.TimeZoneSetting
import me.jagajaga.suslik.ui.SusApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * The owner's time zone on the server (GET/PUT /api/v1/settings/time-zone): what it uses now and where that came from.
 * The phone tells the server its own zone on every request (core TimeZoneSetting.Header). A server without it answers
 * 404 and Settings shows no row.
 */
object SusTimeZone {
  const val TITLE = "Time zone"

  /** The server's last answer in this run of the app (the row is there at once when Settings opens again). */
  @Volatile var last: TimeZoneSetting? = null
    private set

  /** GET: [done] on the UI thread with the setting, or null when the server has none (an older server, not the owner). */
  fun load(done: (TimeZoneSetting?) -> Unit) {
    SusApi.callCoded("GET", TimeZoneSetting.PATH, null) { text, error ->
      val s = text?.let { runCatching { TimeZoneSetting.parse(it) }.getOrNull() }
      UI.post {
        if (s != null) last = s
        else if (error != null && error.status in 400..499) last = null // gone or not allowed: no row
        done(if (error == null) s else last)
      }
    }
  }

  /** PUT [zone] as the override (null: back to automatic); [done] on the UI thread with the new setting, null on failure. */
  fun choose(zone: String?, done: (TimeZoneSetting?) -> Unit) {
    SusApi.callCoded("PUT", TimeZoneSetting.PATH, TimeZoneSetting.putBody(zone)) { text, error ->
      val s = text?.let { runCatching { TimeZoneSetting.parse(it) }.getOrNull() }
      UI.post {
        if (s != null) last = s
        else UI.showToast(if (error?.status == 400) "Your server doesn't know this time zone." else PlainReason.of(error?.status ?: 0, error?.message), Toast.LENGTH_LONG)
        done(s)
      }
    }
  }
}

/**
 * Settings ▸ Time zone: "Automatic (zone, where it came from)" and every zone the phone knows, searchable. Choosing
 * one sets it on the server for him; Automatic goes back to the zone the server works out itself.
 */
// feature: settings.time_zone
class SusTimeZoneController(context: Context, tdlib: Tdlib, private val thisDevice: Long) : SusList(context, tdlib), Menu {
  override fun getId(): Int = R.id.controller_suslikTimeZone
  override fun getName(): CharSequence = SusTimeZone.TITLE
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  /** One row per zone: where the phone knows the IANA names (Android 15), an old alias ("Africa/Asmera") is left out. */
  private val zones: List<String> = TimeZoneSetting.zones().filter {
    android.os.Build.VERSION.SDK_INT < 35 || runCatching { android.icu.util.TimeZone.getIanaID(it) == it }.getOrDefault(true)
  }
  private var setting: TimeZoneSetting? = SusTimeZone.last
  private var query = ""
  private var saving = false

  override fun items(): List<ListItem> = buildList {
    val s = setting
    val group = R.id.btn_suslikTimeZonePick
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val chosen = s?.override
    if (query.isEmpty()) {
      // his choice sits under Automatic, where he sees it without scrolling the list for it
      addCard(listOfNotNull(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikTimeZoneAuto, 0,
        s?.automaticOption(thisDevice) ?: "Automatic", group, s != null && chosen == null),
        chosen?.let { zoneRow(it, true) }))
      addNote("Your assistant uses this time zone for the times it tells you. Automatic takes it from your devices and your calendar.")
    }
    val shown = TimeZoneSetting.search(zones, query).filter { query.isNotEmpty() || it != chosen }
    if (shown.isEmpty()) {
      addNote("No time zone has that name.")
      return@buildList
    }
    addCard(shown.map { z -> zoneRow(z, z == chosen) })
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
  }

  private fun zoneRow(zone: String, checked: Boolean) =
    ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikTimeZoneEntry, 0, TimeZoneSetting.label(zone), R.id.btn_suslikTimeZonePick, checked).setData(zone)

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    // the automatic option says its zone and where it came from: it wraps rather than cuts that short
    view.setAllowMultiLineName(true)
  }

  override fun onReady() {
    SusTimeZone.load { s ->
      if (isDestroyed) return@load
      if (s != null) { setting = s; rebuild() }
    }
  }

  override fun onClick(v: View) {
    if (saving) return
    val zone: String? = when (v.id) {
      R.id.btn_suslikTimeZoneAuto -> null
      R.id.btn_suslikTimeZoneEntry -> (v.tag as? ListItem)?.data as? String ?: return
      else -> return
    }
    if (setting != null && setting?.override == zone) { navigateBack(); return }
    saving = true
    SusTimeZone.choose(zone) { s ->
      saving = false
      if (isDestroyed) return@choose
      if (s != null) { setting = s; navigateBack() } else rebuild()
    }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_search) header.addSearchButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_search) openSearchMode()
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    this.query = query.trim()
    rebuild()
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    if (query.isNotEmpty()) {
      query = ""
      rebuild()
    }
  }
}
