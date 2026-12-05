/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.os.Build
import android.widget.Toast
import me.jagajaga.suslik.core.DemoSecrets
import me.jagajaga.suslik.core.PhoneForget
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.SusDemo
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Settings → Secrets: the gateway's /api/v1/secrets for the pages (suslik-gateway docs/API.md "Secrets"). Reads the
 * overview, payments and self-administration views (no value is ever in them: set + last 4, brand + last 4), and sends
 * one change at a time: built and signed right before sending (fresh id, nonce and time, this device's id), after the
 * fingerprint, face or passcode unless the change only takes power away. A secret change is then followed until the
 * host applied it or said why not. Nothing here logs a value; the demo logs ops and the host's sentences for smoke.
 */
// feature: settings.secrets
object SusSecrets {
  private val random = SecureRandom()
  private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sus-secrets").apply { isDaemon = true } }

  /** The last answers (owner's view only, never a value); the pages render from these and reload on open. */
  var overview: JSONObject? = null
    private set
  var payments: JSONObject? = null
    private set
  var selfadmin: JSONObject? = null
    private set
  /** The server has no panel, or this is not the owner's account: the section is hidden. */
  var hidden = false
    private set

  /** Slack workspaces he added on this page that the server does not list yet (nothing saved for them yet). */
  val newWorkspaces = linkedSetOf<String>()

  private fun client(): SecretsClient? {
    val offline = "No connection to your server. Try again in a moment."
    if (SusDemo.isActive) {
      DemoSecrets.INSTANCE.setDeviceName(Build.MODEL)
      return SecretsClient(DemoSecrets.INSTANCE, offline)
    }
    val server = SusEngine.sessionServer() ?: return null
    val token = SusEngine.sessionToken() ?: return null
    return SecretsClient(SecretsClient.http(server, token), offline)
  }

  /** The sign-in the app has now, for comparing only; null when signed out. */
  fun account(): String? {
    val server = SusEngine.sessionServer() ?: return null
    val token = SusEngine.sessionToken() ?: return null
    return "$server\n$token"
  }

  /** One call off the main thread; [then] runs on it with the outcome. */
  fun call(method: String, path: String, body: String?, then: (SecretsClient.Result) -> Unit) {
    io.execute {
      val c = client()
      val r = c?.call(method, path, body)
      UI.post {
        if (r != null) then(r)
        else then(SecretsClient(SecretsClient.Transport { _, _, _ -> throw java.io.IOException() }, "Not signed in.").get(path))
      }
    }
  }

  private fun json(path: String, c: ViewController<*>?, then: (JSONObject?) -> Unit) = call("GET", path, null) { r ->
    if (r.ok()) return@call then(r.json())
    val p = r.problem
    if (p.action == Secrets.Action.HIDE) hidden = true
    if (c != null && !c.isDestroyed && p.action != Secrets.Action.HIDE) UI.showToast(p.message, Toast.LENGTH_LONG)
    then(null)
  }

  fun loadOverview(c: ViewController<*>?, then: (JSONObject?) -> Unit) = json(Secrets.BASE, c) { j ->
    if (j != null) { overview = j; hidden = false }
    then(j)
  }

  fun loadPayments(c: ViewController<*>?, then: (JSONObject?) -> Unit) = json("${Secrets.BASE}/payments", c) { j ->
    if (j != null) payments = j
    then(j)
  }

  fun loadSelfadmin(c: ViewController<*>?, then: (JSONObject?) -> Unit) = json("${Secrets.BASE}/selfadmin", c) { j ->
    if (j != null) selfadmin = j
    then(j)
  }

  /** Overview, payments and self-administration together; [then] once all three answered. */
  fun loadAll(c: ViewController<*>?, then: () -> Unit) {
    var left = 3
    val one: (JSONObject?) -> Unit = { if (--left == 0) then() }
    loadOverview(c, one)
    loadPayments(c, one)
    loadSelfadmin(c, one)
  }

  /** This phone's key is one the host takes changes from. */
  fun enrolled(o: JSONObject? = overview): Boolean = SusPhoneKey.publicKey()?.let { Secrets.enrolled(o, it) } ?: false

  fun thisDevice(o: JSONObject? = overview): Long = o?.optJSONObject("thisDevice")?.optLong("id", -1) ?: -1

  // ---------------------------------------------------------------- one change

  // feature: secrets.step_up
  /**
   * Sends one change. [what] is the line the prompt shows ("Set OPENAI_API_KEY"). [done] gets the host's answer (or
   * null when nothing was sent or it was refused before reaching the host); its message was shown already.
   * [forget]: this change is "Forget this phone"; its answers decide about the phone's key ([answerForget]).
   */
  fun send(page: SusSecretsPage, op: String, args: JSONObject, what: String, secret: String? = null, forget: PhoneForget? = null, done: (Secrets.Change?) -> Unit = {}) {
    val o = overview
    if (o == null || thisDevice(o) < 0) {
      loadOverview(page) { j -> if (j != null && thisDevice(j) >= 0) send(page, op, args, what, secret, forget, done) else done(null) }
      return
    }
    if (Secrets.needsSignature(op) && SusPhoneKey.isUnreadable()) {
      UI.showToast(SusPhoneKey.cannotRead() + if (Secrets.carriesTyped(op, args)) "\nType it again to save it." else "", Toast.LENGTH_LONG)
      return done(null)
    }
    if (Secrets.needsSignature(op) && op != "device.enroll" && !enrolled(o)) {
      offerSetUp(page, "This phone is not set up for changes yet.")
      return done(null)
    }
    if (Secrets.needsSignature(op) && !SusPhoneKey.canSign(page)) {
      UI.showToast(SusPhoneKey.cannotSign(), Toast.LENGTH_LONG)
      return done(null)
    }
    val key = when {
      !Secrets.needsSignature(op) -> SusPhoneKey.forUnsigned()
      op == "device.enroll" -> SusPhoneKey.ensure()
      else -> SusPhoneKey.publicKey()
    }
    if (key == null) {
      if (SusPhoneKey.isUnreadable()) UI.showToast(SusPhoneKey.cannotRead(), Toast.LENGTH_LONG)
      return done(null)
    }
    // Built and signed right before sending: the gateway and the host take it for 5 minutes, once.
    val payload = Secrets.payload(Secrets.newId(random), op, args, System.currentTimeMillis(), Secrets.newNonce(random), thisDevice(o))
    if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets op $op signed=${Secrets.needsSignature(op)}")
    val post = { sig: String? ->
      if (forget != null) {
        forget.sent(JSONObject(payload).getString("id"))
        forgetting = forget
      }
      call("POST", "${Secrets.BASE}/changes", Secrets.body(payload, key, sig, secret)) { r -> answered(page, op, args, what, r, forget, done) }
    }
    if (!Secrets.needsSignature(op)) return post(null)
    val title = if (op == "device.enroll") "Set up this phone" else "Confirm the change"
    SusPhoneKey.sign(page, title, what, payload) { sig ->
      if (sig != null) post(sig) else {
        if (Secrets.carriesTyped(op, args)) UI.showToast("Not sent. Type it again to save it.", Toast.LENGTH_SHORT)
        done(null)
      }
    }
  }

  private fun answered(page: SusSecretsPage, op: String, args: JSONObject, what: String, r: SecretsClient.Result, forget: PhoneForget?, done: (Secrets.Change?) -> Unit) {
    if (!r.ok()) {
      val p = r.problem
      if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets refused $op ${p.code} ${p.action}")
      problem(page, op, args, what, p)
      if (forget != null) {
        if (!PhoneForget.neverTaken(p.status)) answerForget(forget, null) else if (forgetting === forget) forgetting = null
      }
      return done(null)
    }
    val j = r.json()
    if (j == null) {
      forget?.let { answerForget(it, null) }
      return done(null)
    }
    val change = Secrets.change(j)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets answer $op ok=${change.ok()} ${change.phase} ${change.message}")
    val said = change.message.ifEmpty { if (change.phase == Secrets.Phase.WAITING) "Sent. Your server is still working on it." else "" }
    if (change.mustSignAgain()) {
      // a connector change the server could not apply as signed: what he typed is gone with it
      UI.showToast(when (change.code) {
        "stale" -> "It changed since you read it. Open it again, then approve."
        else -> "Not applied. Approve again to sign it again."
      } + if (said.isNotEmpty()) "\n$said" else "", Toast.LENGTH_LONG)
    } else if (said.isNotEmpty()) UI.showToast(said, if (change.ok()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG)
    forget?.let { answerForget(it, change) }
    if (!change.settled()) follow(change, op)
    done(change)
  }

  /** "Forget this phone" went out and has no final answer yet: which change the status checks may finish. */
  private var forgetting: PhoneForget? = null

  /** Only the final yes to [forget] removes the key here; any other [answer] (null: an unclear one) does not. */
  private fun answerForget(forget: PhoneForget, answer: Secrets.Change?) {
    if (forgetting !== forget) return
    val remove = forget.removesKey(answer, account(), SusPhoneKey.publicKey())
    if (answer != null && answer.settled()) forgetting = null
    if (remove) SusPhoneKey.forget()
    else if (answer == null || answer.phase != Secrets.Phase.DONE) {
      UI.showToast("Forgetting this phone wasn't confirmed, so it didn't remove the key.", Toast.LENGTH_LONG)
    }
  }

  /** What the screen does about a refusal: the server's sentence, then the way on (docs/API.md "Errors"). */
  private fun problem(page: SusSecretsPage, op: String, args: JSONObject, what: String, p: Secrets.Problem) {
    when (p.action) {
      Secrets.Action.ENROLL -> offerSetUp(page, p.message)
      Secrets.Action.CONFIRM_AGAIN -> if (Secrets.carriesTyped(op, args)) {
        UI.showToast(p.message + "\nType it again to save it.", Toast.LENGTH_LONG)
      } else if (!page.isDestroyed) {
        page.showOptions(p.message, intArrayOf(R.id.btn_suslikSecureAgain, R.id.btn_cancel),
          arrayOf("Confirm again", page.context().getString(R.string.Cancel)),
          intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
          intArrayOf(R.drawable.baseline_fingerprint_24, R.drawable.baseline_cancel_24)) { _, id ->
          if (id == R.id.btn_suslikSecureAgain) send(page, op, args, what) { page.reload() }
          true
        }
      }
      Secrets.Action.WAIT -> UI.showToast(p.message + " " + waitText(p.retryAfterSec), Toast.LENGTH_LONG)
      // a connector's proposal changed under him: read again (the page reloads), then ask again
      Secrets.Action.STALE -> UI.showToast("It changed since you read it. Open it again, then approve." + if (p.message.isNotEmpty()) "\n" + p.message else "", Toast.LENGTH_LONG)
      Secrets.Action.HIDE -> {
        hidden = true
        UI.showToast(p.message, Toast.LENGTH_LONG)
        if (!page.isDestroyed) page.navigateBack()
      }
      else -> UI.showToast(p.message, Toast.LENGTH_LONG)
    }
  }

  private fun waitText(sec: Int): String = when {
    sec <= 0 -> ""
    sec < 90 -> "Try again in $sec s."
    else -> "Try again in ${(sec + 59) / 60} min."
  }

  fun offerSetUp(page: SusSecretsPage, why: String) {
    if (page.isDestroyed) return
    page.showOptions(why + "\nSet it up once with the 6-digit code of your authenticator.",
      intArrayOf(R.id.btn_suslikSecureSetup, R.id.btn_cancel),
      arrayOf("Set up this phone", page.context().getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_fingerprint_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikSecureSetup) setUp(page)
      true
    }
  }

  /** Once per phone: the authenticator's code proves it is the owner; the key is made here and signs its own set-up. */
  fun setUp(page: SusSecretsPage) {
    val group = page.openInputAlert("Set up this phone",
      "6-digit code from your authenticator", R.string.Done, R.string.Cancel,
      if (SusDemo.isActive) DemoSecrets.CODE else "", { input, result ->
        val code = result.trim().replace(" ", "")
        if (!code.matches(Regex("\\d{6}"))) return@openInputAlert false
        input.setText("")
        val name = (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL).trim()
        send(page, "device.enroll", JSONObject().put("code", code).put("name", name), "Let this phone make changes") {
          page.reload()
        }
        true
      }, true)
    group?.editText?.let { SusSecretsPage.secretField(it, android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD) }
  }

  // ---------------------------------------------------------------- following a change to its apply

  // feature: secrets.apply_status
  /** The change being followed (a secret op staged on the host), and the pages that show it. */
  class Followed(val id: String, val op: String, var change: Secrets.Change, val since: Long)

  var followed: Followed? = null
    private set
  private val listeners = linkedSetOf<() -> Unit>()

  fun listen(l: () -> Unit) { listeners.add(l) }
  fun unlisten(l: () -> Unit) { listeners.remove(l) }
  private fun changed() = listeners.toList().forEach { it() }

  private fun follow(change: Secrets.Change, op: String) {
    val f = Followed(change.id, op, change, System.currentTimeMillis())
    followed = f
    changed()
    poll(f)
  }

  private fun poll(f: Followed) {
    val wait = Secrets.nextPollMs(System.currentTimeMillis() - f.since)
    if (followed !== f) return
    if (wait < 0) return changed() // its line now says there is no outcome
    UI.post({
      if (followed !== f) return@post
      call("GET", "${Secrets.BASE}/changes/${f.id}", null) { r ->
        if (followed !== f) return@call
        val c = r.json()?.let { Secrets.change(it) }
        val forget = forgetting
        if (c != null && c.settled() && forget != null && forget.id() == f.id) answerForget(forget, c)
        if (c != null && c.phase != f.change.phase) {
          val was = f.change
          f.change = c
          if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets apply ${f.op} ${c.phase} ${c.applyMessage}")
          if (was.phase == Secrets.Phase.WAITING && c.message.isNotEmpty()) UI.showToast(c.message, if (c.ok()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG)
          if (c.phase == Secrets.Phase.FAILED) UI.showToast("Not applied: " + c.applyMessage, Toast.LENGTH_LONG)
          if (c.settled()) loadOverview(null) { changed() } else changed()
        }
        if (c == null || !c.settled()) poll(f)
      }
    }, wait)
  }

  /** "OpenAI API key: applying", for the status row; null when nothing is followed. */
  fun followedLine(): Pair<String, Boolean>? {
    val f = followed ?: return null
    val c = f.change
    val keys = c.keys.joinToString(", ") { keyName(it) }.ifEmpty { f.op }
    val restarts = c.keys.any { k -> Secrets.secret(overview, k)?.optBoolean("restartsAssistant", false) == true }
    val waited = System.currentTimeMillis() - f.since
    // never left "applying" for ever: past the close follow it says so, and past the last poll that it has no answer
    if (!c.settled() && waited >= Secrets.FOLLOW_MAX_MS) return "$keys: no outcome after ${waited / 60_000} min. Your server never confirmed it; open Secrets later to check." to true
    val slow = if (!c.settled() && waited >= Secrets.FOLLOW_MS) " (still waiting after ${waited / 60_000} min)" else ""
    return when (c.phase) {
      Secrets.Phase.WAITING -> "Sent: waiting for your server$slow" to false
      Secrets.Phase.STAGED -> "$keys: waiting for your server to apply it$slow" to false
      Secrets.Phase.APPLYING -> (if (restarts) "$keys: applying, the assistant restarts$slow"
        else "$keys: applying$slow") to false
      Secrets.Phase.APPLIED -> "$keys: " + c.applyMessage.ifEmpty { "applied" } to false
      Secrets.Phase.FAILED -> "$keys: not applied" + c.applyMessage.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty() to true
      Secrets.Phase.REFUSED -> c.message to true
      Secrets.Phase.DONE -> c.message to false
    }
  }

  /** Forget everything (sign-out, another account). */
  fun reset() {
    overview = null; payments = null; selfadmin = null; hidden = false; followed = null
    newWorkspaces.clear()
  }
}
