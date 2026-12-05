/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import kotlinx.coroutines.suspendCancellableCoroutine
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.SusFunctions
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.telegram.TdlibManager

/** Gateway calls through the engine's signed-in session (the engine adds the token and base URL). */
object SusApi {
  /** [done] gets the response JSON text, or null and the error message. */
  fun call(method: String, path: String, body: String?, done: (String?, String?) -> Unit) {
    try {
      TdlibManager.instance().current().client().send(SusFunctions.Api(method, path, body)) { r ->
        if (r is TdApi.Text) done(r.text, null) else done(null, me.jagajaga.suslik.core.PlainReason.of(r, null))
      }
    } catch (t: Throwable) {
      done(null, me.jagajaga.suslik.core.PlainReason.of(t))
    }
  }

  /** As [call], but a failure keeps the gateway's error code (file_gone, bad_path…): [done] gets the JSON text or it. */
  // feature: notes
  fun callCoded(method: String, path: String, body: String?, done: (String?, GatewayError?) -> Unit) {
    try {
      TdlibManager.instance().current().client().send(SusFunctions.Api(method, path, body, true)) { r -> answer(r, done) }
    } catch (t: Throwable) {
      done(null, GatewayError(0, t.toString(), ""))
    }
  }

  /** GETs a gateway answer that is a file (a path under /api/v1 with its query) into [dest]. */
  // feature: notes
  fun fetch(path: String, dest: java.io.File, done: (java.io.File?, GatewayError?) -> Unit) {
    try {
      TdlibManager.instance().current().client().send(SusFunctions.Fetch(path, dest.path)) { r ->
        answer(r) { saved, err -> done(saved?.let { java.io.File(it) }, err) }
      }
    } catch (t: Throwable) {
      done(null, GatewayError(0, t.toString(), ""))
    }
  }

  private fun answer(r: TdApi.Object, done: (String?, GatewayError?) -> Unit) {
    if (r is TdApi.Text) done(r.text, null)
    else done(null, (r as? TdApi.Error)?.let { GatewayError.of(it.code, it.message) } ?: GatewayError(0, "?", ""))
  }

  class Failure(message: String) : Exception(message)

  /** GET as a coroutine; throws [Failure] with the server's message. */
  suspend fun get(path: String): JSONObject = suspendCancellableCoroutine { cont ->
    call("GET", path, null) { json, err ->
      cont.resumeWith(if (json != null) runCatching { JSONObject(json) } else Result.failure(Failure(err ?: me.jagajaga.suslik.core.PlainReason.FAILED)))
    }
  }

  fun q(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
