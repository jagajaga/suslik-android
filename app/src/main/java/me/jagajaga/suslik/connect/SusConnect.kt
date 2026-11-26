/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.DemoConnect
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.tool.UI
import java.util.concurrent.Executors

/**
 * Settings ▸ Connections: the gateway's /api/v1/connect (suslik docs/API.md "Connections"), on the Secrets screens' own
 * line to the server (SecretsClient: the error's code, no sign-out on a refusal), the offline demo's connector in the
 * demo. Keeps the last overview for the pages and whether the server has Connections at all (the Settings row).
 * Nothing here logs a value: a token, a password and a Google code are sent once and dropped.
 */
// feature: connect.list
object SusConnect {
  private const val PREFS = "suslik_connect"
  private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sus-connect").apply { isDaemon = true } }

  /** The last overview (null before the first answer). */
  var overview: Connect.Overview? = null
    private set

  private fun client(): SecretsClient? {
    val offline = tr("No connection to your server. Try again in a moment.", "Нет связи с сервером. Попробуйте чуть позже.")
    if (SusDemo.isActive) return SecretsClient(DemoConnect.INSTANCE, offline)
    val server = SusEngine.sessionServer() ?: return null
    val token = SusEngine.sessionToken() ?: return null
    return SecretsClient(SecretsClient.http(server, token), offline)
  }

  /** One call off the main thread; [then] runs on it with the outcome. */
  fun call(method: String, path: String, body: JSONObject?, then: (SecretsClient.Result) -> Unit) {
    val text = body?.toString()
    io.execute {
      val r = client()?.call(method, path, text)
        ?: SecretsClient(SecretsClient.Transport { _, _, _ -> throw java.io.IOException() }, tr("Not signed in.", "Вы не вошли.")).get(path)
      UI.post { then(r) }
    }
  }

  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The server answered Connections before (the Settings row is there as soon as the page opens). */
  fun isAvailable(c: Context): Boolean = prefs(c).getBoolean("available", false)

  /**
   * GET /api/v1/connect. [then] gets the overview, or null with the problem; a server without the connector (501
   * not_enabled) or another account (403 owner_only) hides the row from then on.
   */
  fun load(c: Context, then: (Connect.Overview?, Secrets.Problem?) -> Unit) = call("GET", Connect.BASE, null) { r ->
    val o = if (r.ok()) Connect.overview(r.json()) else null
    if (o != null) {
      overview = o
      prefs(c).edit().putBoolean("available", true).apply()
    } else if (r.problem?.action == Secrets.Action.HIDE) {
      overview = null
      prefs(c).edit().putBoolean("available", false).apply()
    }
    then(o, if (o == null) r.problem ?: Secrets.problem(500, null, null, tr("Not an answer about connections.", "Ответ сервера не о подключениях.")) else null)
  }

  /** "2 connected · 1 needs you", the Settings row's line. */
  fun summary(o: Connect.Overview?): String {
    if (o == null) return tr("Google, WhatsApp, Telegram, Tailscale", "Google, WhatsApp, Telegram, Tailscale")
    val (ok, needs, _) = Connect.counts(o).let { Triple(it[0], it[1], it[2]) }
    val moving = o.connections.count { Connect.tone(it) == Connect.Tone.MOVING }
    return listOfNotNull(
      tr("$ok connected", "подключено: $ok"),
      needs.takeIf { it > 0 }?.let { tr(if (it == 1) "1 needs you" else "$it need you", "ждут вас: $it") },
      moving.takeIf { it > 0 }?.let { tr("$it in progress", "в процессе: $it") }
    ).joinToString(" · ")
  }

  /** The row's title in the phone's language (the server's title is English). */
  fun title(id: String, fallback: String): String = when (id) {
    "google" -> tr("Gmail and Calendar", "Gmail и Календарь")
    "whatsapp" -> "WhatsApp"
    "telegram" -> tr("Telegram account", "Аккаунт Telegram")
    "bot" -> tr("Telegram bot", "Бот в Telegram")
    "meetings" -> tr("Meeting notes", "Заметки встреч")
    "tailnet" -> "Tailscale"
    else -> fallback
  }

  /** Forget everything (sign-out, another account, the demo's reset). */
  fun reset() {
    overview = null
  }
}
