/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import me.jagajaga.suslik.core.When

/**
 * Hands the phone's way of showing times to [When], the one place the app formats a time, day or "ago": its time zone
 * (read on every call, so travelling shows), the app's date locale and its day order ("5 Dec" or "Dec 5"), and the
 * phone's 12/24-hour setting.
 */
object SusTime {
  @JvmStatic
  fun install(context: Context) {
    val app = context.applicationContext
    When.use {
      val locale = demoLocale ?: me.jagajaga.suslik.settings.uiLocale()
      When.Style(java.util.TimeZone.getDefault().toZoneId(), locale, android.text.format.DateFormat.is24HourFormat(app),
        me.jagajaga.suslik.settings.datePattern("MMMd", locale), me.jagajaga.suslik.settings.datePattern("yMMMd", locale))
    }
  }

  /** The demo's owner language ("demo-circles-…-ru": a Russian owner's days), or null for the app's own. */
  @Volatile @JvmStatic var demoLocale: java.util.Locale? = null
}
