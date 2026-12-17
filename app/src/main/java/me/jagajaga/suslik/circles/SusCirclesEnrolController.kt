/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.circles.AuditKeys
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Dcbor
import me.jagajaga.suslik.core.circles.Enrolment
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.memory.SusMemoryRows
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Setting circles up on this device (docs/CIRCLES.md §8.2, §15.1 first run 2–3; suslik docs/API.md "The state, and the
 * genesis"). The terminal path: scan the QR the host's `./install module login circles` shows, or type its code; the
 * components are pinned from the QR's hash or the code's HMAC, never from an answer. The app path (a server with no
 * shell): the trust-on-first-use warning first. Then this device makes its approver key (keystore, biometric on every
 * use), the audit key, the recovery code (shown once and typed back), the recovery approver key and the blob (Argon2id,
 * off the main thread), sends the bundle under one HMAC, shows the fingerprint to compare with the terminal's, and pins
 * the genesis once the server's fingerprint is its own. Also: this device as a new approver of an enrolled server
 * (its own QR, then the pins from the enrolled device), and recovery with the code.
 */
// feature: approvers.manage, approvers.recovery
class SusCirclesEnrolController(context: Context, tdlib: Tdlib) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCirclesEnrol
  override fun codeShown(): Boolean = true

  private enum class Step { START, TOFU, MAKING, CODE, SENT, DONE, NEW_DEVICE }

  private var step = Step.START
  private var genesis: JSONObject? = null
  private var code: Enrolment.Code? = null
  private var material: Enrolment.Material? = null
  private var bundle: Map<String, Any>? = null
  private var bundleAt = 0L
  private var signBundle: ((Long) -> Map<String, Any>)? = null
  /** This device's key-agreement key, which the bundle names by hash. */
  private var agreePubs: Map<String, Any>? = null
  private val poll = Runnable { if (!isDestroyed && step == Step.SENT) pollGenesis() }
  /** This device as a new approver: the one-time secret it shows (PROTOCOL.md §14). */
  private var deviceSecret: ByteArray? = null
  private val pinsPoll = Runnable { if (!isDestroyed && step == Step.NEW_DEVICE) pollPins() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val g = genesis ?: return@buildList
    when (step) {
      Step.START -> {
        text(line(g, "text"))
        val rows = ArrayList<ListItem>()
        if (g.optString("state") == "waiting") {
          w("scan")?.let { rows += button(R.id.btn_suslikEnrolScan, R.drawable.xt3000_baseline_qrcode_scan_24, it, SusMemoryRows.GREEN) }
          w("typeCode")?.let { rows += button(R.id.btn_suslikEnrolType, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.BLUE) }
        }
        if (g.optString("state") == "done" || SusCirclesStore.pinned(context()) == null) {
          w("addDevice")?.let { rows += button(R.id.btn_suslikEnrolNewDevice, R.drawable.baseline_fingerprint_24, it, SusMemoryRows.PURPLE) }
          w("recover")?.let { rows += button(R.id.btn_suslikEnrolRecover, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.AMBER) }
        }
        addCard(rows)
      }
      Step.TOFU -> {
        addCard(listOf(row(R.id.btn_suslikEnrolTofu, R.drawable.baseline_warning_24, cw.get("tofu.title").orEmpty(), cw.get("tofu.text"), SusMemoryRows.RED)))
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        addCard(listOfNotNull(
          cw.get("tofu.continue")?.let { button(R.id.btn_suslikEnrolTofuContinue, R.drawable.baseline_check_24, it, SusMemoryRows.AMBER) },
          cw.get("tofu.terminal")?.let { button(R.id.btn_suslikEnrolTofuTerminal, R.drawable.baseline_cancel_24, it, SusMemoryRows.BLUE) },
        ))
      }
      Step.MAKING -> text(line(g, "text"))
      Step.CODE -> material?.let { m ->
        w("recoveryShown")?.let { text(it, true) }
        addCard(listOf(row(R.id.btn_suslikEnrolCode, R.drawable.baseline_vpn_key_24, Proto.groupedCode(m.typedCode()), w("recoveryTypeBack"), SusMemoryRows.AMBER)))
      }
      Step.SENT -> bundle?.let { b ->
        val fp = Enrolment.fingerprint(b)
        addCard(listOf(row(R.id.btn_suslikEnrolFingerprint, R.drawable.baseline_fingerprint_24, Proto.shortFingerprint(fp), cw.get("genesis.compare"), SusMemoryRows.BLUE)))
        text(line(g, "text"))
      }
      Step.DONE -> text(line(g, "text"))
      Step.NEW_DEVICE -> deviceSecret?.let { secret ->
        addCard(listOf(qrRow(R.id.btn_suslikEnrolQr, Enrolment.deviceQr(secret)),
          row(R.id.btn_suslikEnrolCode, R.drawable.baseline_vpn_key_24, Proto.groupedCode(Proto.typedCode(secret)),
            SusApproverKey.publicKey()?.let { Proto.shortFingerprint(Proto.hx(Proto.unb64u(it))) }, SusMemoryRows.BLUE)))
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        addCard(listOfNotNull(w("scan")?.let { button(R.id.btn_suslikEnrolScanPins, R.drawable.xt3000_baseline_qrcode_scan_24, it, SusMemoryRows.GREEN) }))
      }
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikEnrolScan -> SusQr.scan(this, v) { text -> took(text) }
      R.id.btn_suslikEnrolType -> askCode(w("typeCode") ?: return) { typed -> runCatching { Enrolment.parse(typed) }.isSuccess.also { ok -> if (ok) took(typed) } }
      R.id.btn_suslikEnrolTofuContinue -> {
        val secret = genesis?.optString("tofu_secret")?.let { runCatching { Proto.unb64u(it) }.getOrNull() } ?: return
        make(Enrolment.parse(Proto.typedCode(secret)), true)
      }
      R.id.btn_suslikEnrolTofuTerminal -> { step = Step.START; rebuild() }
      R.id.btn_suslikEnrolCode -> {
        if (step != Step.CODE) return
        val m = material ?: return
        askCode(w("recoveryTypeBack") ?: return) { typed ->
          if (!Enrolment.typedBack(m.recoveryCode, typed)) return@askCode false
          sendBundle()
          true
        }
      }
      R.id.btn_suslikEnrolNewDevice -> newDevice()
      R.id.btn_suslikEnrolScanPins -> SusQr.scan(this, v) { text -> pins(text) }
      R.id.btn_suslikEnrolRecover -> askCode(w("recover") ?: return) { typed -> recover(typed); true }
    }
  }

  /** The terminal's QR or code: the components the server shows must match it, or the flow stops (genesis.mismatch). */
  private fun took(text: String) {
    val c = runCatching { Enrolment.parse(text) }.getOrNull() ?: return
    make(c, false)
  }

  private fun make(c: Enrolment.Code, tofu: Boolean) {
    val g = genesis ?: return
    val comps = g.optJSONObject("components")?.let { Dcbor.map(Dcbor.fromJsonValue(it), "components") }
    if (comps == null || (!tofu && !Enrolment.componentsMatch(c, comps, g.opt("components_mac") as? String))) {
      UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
      step = Step.START
      rebuild()
      return
    }
    val pub = SusApproverKey.ensure() ?: return UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    val agree = SusApproverKey.agreePub(context()) ?: return UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    code = c
    step = Step.MAKING
    rebuild()
    Thread {
      val m = Enrolment.material()
      UI.post {
        if (isDestroyed) return@post
        material = m
        // made again when it is sent: writing the code down takes longer than the server takes a bundle's time for
        bundle = null
        signBundle = { ts -> Enrolment.bundle(c.secret, pub, agree, m, comps, ts) }
        agreePubs = Enrolment.agreePubs(pub, agree)
        step = Step.CODE
        rebuild()
      }
    }.start()
  }

  /** How long one bundle is sent again as it is: well inside the 10 minutes the server takes its time for. */
  private val BUNDLE_FRESH_MS = 5 * 60_000L

  /** Sends the bundle made at [ts]; a 422 `clock` (this phone's is off) makes it once more at the server's time. */
  private fun sendBundle(ts: Long = System.currentTimeMillis(), clockTried: Boolean = false) {
    // the same one again while it is fresh: an answer that was lost may have been to this very bundle
    val b = bundle?.takeIf { !clockTried && ts - bundleAt in 0 until BUNDLE_FRESH_MS } ?: signBundle?.invoke(ts) ?: return
    if (b !== bundle) bundleAt = ts
    bundle = b
    val m = material ?: return
    val body = JSONObject().put("session", genesis?.opt("session")).put("bundle", Dcbor.toJson(b)).put("blob", Proto.b64u(m.blobBytes)).put("agree_pubs", JSONObject(agreePubs.orEmpty())).toString()
    SusCirclesStore.send(tdlib, "POST", Circles.GENESIS, body, java.util.UUID.randomUUID().toString()) { json, e ->
      if (json == null) return@send if (!clockTried && e?.code == "clock" && e.serverTime > 0) sendBundle(e.serverTime, true) else refusedWrite(e)
      genesis = JSONObject(json)
      step = Step.SENT
      rebuild()
      UI.post(poll, 2000)
    }
  }

  /** Every 2 s while shown, until done; then the fingerprint must be this device's own before it pins anything. */
  private fun pollGenesis() {
    SusCirclesStore.send(tdlib, "GET", Circles.GENESIS, null, null) { json, _ ->
      if (isDestroyed) return@send
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      if (o != null) genesis = o
      when (o?.optString("state")) {
        "done" -> finish(o)
        "refused", "expired" -> { step = Step.START; load() }
        else -> UI.post(poll, 2000)
      }
    }
  }

  private fun finish(o: JSONObject) {
    val b = bundle ?: return
    val m = material ?: return
    if (!Enrolment.sameGenesis(b, o.optString("fingerprint"))) {
      UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
      return
    }
    SusCirclesStore.pin(context(), Enrolment.fingerprint(b))
    SusApproverKey.keepAuditSeeds(context(), listOf(m.auditSeed))
    material = null      // the recovery code is never kept
    step = Step.DONE
    SusCirclesStore.refresh(context(), tdlib) { navigateBack() }
  }

  /**
   * This device as a new approver (PROTOCOL.md §14): its approver key and agreement key posted as a pending entry
   * under the mac of the secret it shows; the enrolled device types or scans that code, signs approver.add and posts
   * the pins back under the same secret, which this device checks before it pins anything.
   */
  private fun newDevice() {
    val pub = SusApproverKey.ensure() ?: return UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    // without its agreement key this phone could never be given an audit key: it is not offered to the other device, and says so
    val agree = SusApproverKey.agreePub(context()) ?: return UI.showToast(w("cannotConfirm") ?: cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    val secret = Proto.random(16)
    val body = JSONObject().put("pub", pub).put("agree_pub", agree).put("mac", Enrolment.pendingMac(secret, pub, agree)).toString()
    SusCirclesStore.send(tdlib, "POST", Circles.APPROVERS + "/pending", body, java.util.UUID.randomUUID().toString()) { json, e ->
      if (json == null) return@send refusedWrite(e)
      deviceSecret = secret
      step = Step.NEW_DEVICE
      rebuild()
      UI.post(pinsPoll, 3000)
    }
  }

  private fun pollPins() {
    val secret = deviceSecret ?: return
    SusCirclesStore.send(tdlib, "GET", Circles.APPROVERS + "/pending/pins", null, null) { json, _ ->
      if (isDestroyed) return@send
      val p = json?.let { runCatching { JSONObject(it).optJSONObject("pins") }.getOrNull() }
      val pins = p?.optJSONObject("pins")
      if (pins == null) return@send UI.post(pinsPoll, 3000)
      val m = Dcbor.map(Dcbor.fromJsonValue(pins), "pins")
      if (!Enrolment.macOk(Enrolment.pinsMac(secret, m), p.optString("mac"))) return@send UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
      pinAndFinish(m["fingerprint"] as? String ?: return@send)
    }
  }

  /** This device as a new approver: the pins come from the enrolled device (its QR, or the relay under the code), never from the server. */
  private fun pins(text: String) {
    val fp = runCatching { Enrolment.parsePinsQr(text) }.getOrNull() ?: return
    pinAndFinish(fp)
  }

  /** Pins [fp] and replays the log, which takes the audit keys from this device's own wrap in its approver.add. */
  private fun pinAndFinish(fp: String) {
    if (runCatching { Proto.unhex32(fp) }.isFailure) return
    UI.removePendingRunnable(pinsPoll)
    SusCirclesStore.pin(context(), fp)
    SusCirclesStore.refresh(context(), tdlib) { ok ->
      val st = SusCirclesStore.deviceState(context())
      if (!ok || st == CircleLog.DeviceState.NOT_APPROVER) return@refresh UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
      navigateBack()
    }
  }

  /**
   * Recovery on a new device: the code opens the blob the chain names; the genesis is the one whose recovery key is the
   * code's own and whose components the blob pins; its recovery approver signs approver.add for this device, with every
   * audit key the code opens (the blob's, and those wrapped to it since) wrapped to this device's own key.
   */
  private fun recover(typed: String) {
    val codeBytes = runCatching { Proto.untypedCode(typed) }.getOrNull() ?: return
    val pub = SusApproverKey.ensure() ?: return UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    val agree = SusApproverKey.agreePub(context()) ?: return UI.showToast(w("cannotConfirm") ?: cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    SusCirclesStore.send(tdlib, "GET", Circles.LOGS, null, null) { logsJson, e1 ->
      val logs = logsJson?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send refusedWrite(e1)
      SusCirclesStore.send(tdlib, "GET", Circles.RECOVERY, null, null) { blobJson, e2 ->
        val blob = blobJson?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send refusedWrite(e2)
        Thread {
          val result = runCatching {
            val g = Proto.unb64u(logs.getString("genesis"))
            val log = CircleLog(Proto.fingerprint(g))
            log.merge(logs)
            val st = log.state()
            val contents = Enrolment.recover(codeBytes, Proto.unb64u(blob.getString("blob")), st, System.currentTimeMillis())
            val recId = Proto.keyId(Proto.pubOfScalar(contents.recoveryApprover))
            val seeds = AuditKeys.recovered(st, contents, blob.optJSONArray("audit_wraps"))
            val add = AuditKeys.add(log, pub, agree, seeds)
            // signed now, and again at the server's time for its one clock retry (SusCirclesStore.sendAtOnce); this log
            // is the one fetched here, so a 409 heads is shown, never signed again against it
            var ctr = log.maxCounter(recId)                // a new counter for each signature, the retry's too
            val signAt = { ts: Long ->
              val prepared = Circles.prepare(log, "approver.add", recId, ++ctr, listOf(add.leaf), ts)
              Circles.body(prepared.signed(Proto.unb64u(Proto.signRaw(Proto.privFromScalar(contents.recoveryApprover), prepared.message))), add.beside)
            }
            Triple(log.pinned, seeds, signAt)
          }
          UI.post {
            if (isDestroyed) return@post
            val (fp, seeds, signAt) = result.getOrNull() ?: return@post UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
            val body = runCatching { signAt(System.currentTimeMillis()) }.getOrNull() ?: return@post UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
            SusCirclesStore.sendAtOnce(tdlib, "POST", Circles.APPROVERS, body, signAt, null, { null }) { ok, e ->
              if (ok == null) return@sendAtOnce refusedWrite(e)
              SusCirclesStore.pin(context(), fp)
              SusApproverKey.keepAuditSeeds(context(), seeds)
              SusCirclesStore.refresh(context(), tdlib) { navigateBack() }
            }
          }
        }.start()
      }
    }
  }

  override fun load() {
    api("GET", Circles.GENESIS, cache = false) { o ->
      genesis = o
      answer = o
      if (step == Step.START && o.optString("path") == "app" && o.optString("state") == "waiting") step = Step.TOFU
      retitle()
      rebuild()
    }
  }

  override fun destroy() {
    super.destroy()
    UI.removePendingRunnable(poll)
    UI.removePendingRunnable(pinsPoll)
    material = null
    deviceSecret = null
  }
}
