/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.widget.Toast
import me.jagajaga.suslik.core.SecureOps
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import java.security.SecureRandom

/**
 * Settings → Secrets & payments: the host's view (GET /api/v1/secure) and one change at a time (POST
 * /api/v1/secure/ops), signed by this phone's key after the owner's fingerprint (SusPhoneKey). The gateway only
 * carries it; the host (suslik selfadmin/appops.py) checks the signature, its age and that it is new.
 */
// feature: settings.secrets
object SusSecure {
  private val random = SecureRandom()
  /** The last view, for the pages under the root (each reloads it on open). */
  var view: JSONObject = JSONObject()
    private set

  fun api(c: ViewController<*>, method: String, path: String, body: String?, then: (JSONObject?, String?) -> Unit) {
    c.tdlib().client().send(SusFunctions.Api(method, path, body)) { r ->
      UI.post {
        when (r) {
          is TdApi.Text -> then(runCatching { JSONObject(r.text) }.getOrNull(), null)
          is TdApi.Error -> then(null, r.message)
          else -> then(null, "?")
        }
      }
    }
  }

  fun load(c: ViewController<*>, then: (JSONObject) -> Unit) = api(c, "GET", "/api/v1/secure", null) { j, err ->
    if (c.isDestroyed) return@api
    if (j != null) { view = j; then(j) } else UI.showToast(err ?: "?", Toast.LENGTH_LONG)
  }

  /** This phone's key is one the host accepts changes from. */
  fun enrolled(v: JSONObject = view): Boolean = SusPhoneKey.publicKey()?.let { SecureOps.enrolled(v, SecureOps.fingerprint(it)) } ?: false

  /**
   * One change: signed after the fingerprint when it needs to be ([what] is what the prompt says), sent, and the
   * host's answer given to [done] (ok, message) on the UI thread; the message was shown already.
   */
  fun send(c: ViewController<*>, op: String, args: JSONObject, what: String, done: (Boolean, String) -> Unit = { _, _ -> }) {
    val key = SusPhoneKey.ensure()
    val id = SecureOps.newId(random)
    val payload = SecureOps.payload(id, op, args, System.currentTimeMillis(), SecureOps.newNonce(random))
    if (SusDemo.isActive) android.util.Log.i("Suslik", "secure op $op signed=${SecureOps.needsSignature(op)}")
    val post = { sig: String? ->
      api(c, "POST", "/api/v1/secure/ops", SecureOps.body(payload, key, sig)) { j, err -> answer(c, op, id, j, err, 0, done) }
    }
    if (!SecureOps.needsSignature(op)) return post(null)
    if (op != "device.enroll" && !enrolled()) {
      UI.showToast(tr("Set up this phone first (Secrets & payments → Set up this phone).",
        "Сначала настройте телефон (Секреты и платежи → Настроить этот телефон)."), Toast.LENGTH_LONG)
      return done(false, "")
    }
    if (!SusPhoneKey.canSign(c)) {
      UI.showToast(tr("Set up a fingerprint on this phone first (Android settings → Security).",
        "Сначала добавьте отпечаток в настройках Android (Безопасность)."), Toast.LENGTH_LONG)
      return done(false, "")
    }
    SusPhoneKey.sign(c, tr("Confirm with your fingerprint", "Подтвердите отпечатком"), what, payload) { sig ->
      if (sig != null) post(sig) else done(false, "")
    }
  }

  /** The host takes a moment (a systemd unit per request): wait for its answer by id. */
  private fun answer(c: ViewController<*>, op: String, id: String, j: JSONObject?, err: String?, tries: Int, done: (Boolean, String) -> Unit) {
    if (j == null) {
      UI.showToast(err ?: "?", Toast.LENGTH_LONG)
      return done(false, err ?: "")
    }
    if (j.optString("state") == "pending" && tries < 30) {
      UI.post({ api(c, "GET", "/api/v1/secure/ops/$id", null) { jj, e -> answer(c, op, id, jj, e, tries + 1, done) } }, 1500)
      return
    }
    val ok = j.optString("state") == "done" && j.optBoolean("ok")
    val message = if (j.optString("state") == "done") j.optString("message") else tr("The server has not answered yet; look again in a minute.", "Сервер ещё не ответил; посмотрите через минуту.")
    if (SusDemo.isActive) android.util.Log.i("Suslik", "secure answer $op ok=$ok $message")
    if (message.isNotEmpty()) UI.showToast(message, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG)
    done(ok, message)
  }
}
