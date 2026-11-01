/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import kotlinx.coroutines.suspendCancellableCoroutine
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
        if (r is TdApi.Text) done(r.text, null) else done(null, (r as? TdApi.Error)?.message ?: "?")
      }
    } catch (t: Throwable) {
      done(null, t.toString())
    }
  }

  class Failure(message: String) : Exception(message)

  /** GET as a coroutine; throws [Failure] with the server's message. */
  suspend fun get(path: String): JSONObject = suspendCancellableCoroutine { cont ->
    call("GET", path, null) { json, err ->
      cont.resumeWith(if (json != null) runCatching { JSONObject(json) } else Result.failure(Failure(err ?: "?")))
    }
  }

  fun q(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
