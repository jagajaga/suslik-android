/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.widget.Toast
import me.jagajaga.suslik.core.SusFunctions
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI

/**
 * The owner's switch for the gateway's Telegram mirror (every chat also in a topic of his DM with the
 * bot): GET/PATCH /api/v1/settings. What the server last said is kept on the phone, so the row in
 * Settings → Interface → Chats is there (or not) as soon as the page opens.
 */
// feature: settings.telegram_mirror
object SusTelegramMirror {
  private const val PREFS = "suslik_telegram_mirror"

  @JvmStatic fun title(): String = tr("Copy chats to Telegram", "Копировать чаты в Telegram")
  @JvmStatic fun hint(): String = tr(
    "Every Суслик chat also appears as a topic in your Telegram chat with the bot, with your messages and the replies. You can continue a chat there.",
    "Каждый чат Суслика появляется темой в вашем чате с ботом в Telegram — с вашими сообщениями и ответами. Там чат можно продолжить.")

  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
  @JvmStatic fun isAvailable(c: Context): Boolean = prefs(c).getBoolean("available", false)
  @JvmStatic fun isEnabled(c: Context): Boolean = prefs(c).getBoolean("enabled", true)

  private fun store(c: Context, j: JSONObject) {
    val m = j.optJSONObject("telegramMirror") ?: return
    prefs(c).edit().putBoolean("available", m.optBoolean("available")).putBoolean("enabled", m.optBoolean("enabled", true)).apply()
  }

  private fun call(c: Context, tdlib: Tdlib, method: String, body: String?, then: Runnable?) {
    tdlib.client().send(SusFunctions.Api(method, "/api/v1/settings", body)) { r ->
      UI.post {
        when (r) {
          is TdApi.Text -> runCatching { store(c, JSONObject(r.text)) }
          is TdApi.Error -> if (method != "GET") UI.showToast(r.message, Toast.LENGTH_LONG)
        }
        then?.run()
      }
    }
  }

  /** Asks the server for the current state; [then] runs on the UI thread afterwards. */
  @JvmStatic fun load(c: Context, tdlib: Tdlib, then: Runnable?) = call(c, tdlib, "GET", null, then)

  @JvmStatic fun setEnabled(c: Context, tdlib: Tdlib, on: Boolean, then: Runnable?) {
    prefs(c).edit().putBoolean("enabled", on).apply()
    call(c, tdlib, "PATCH", JSONObject().put("telegramMirror", on).toString(), then)
  }
}
