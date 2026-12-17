/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Dcbor
import me.jagajaga.suslik.core.circles.Enrolment
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.Recovery
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Settings ▸ Circles ▸ Approving devices and the recovery code (docs/CIRCLES.md §8.2): every approver key the verified
 * chain holds (this device marked), adding a device both ways (scan the new device's QR here, or show this device's
 * own QR for an enrolled one to scan, then take the pins from it, never from the server), removing one (also on the
 * direct path), and "New recovery code", which needs the current code: it derives the old recovery approver key,
 * makes a new code, recovery key, audit key and blob, and signs recovery.rotate with the OLD recovery key.
 */
// feature: approvers.manage, approvers.recovery
class SusApproversController(context: Context, tdlib: Tdlib) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikApprovers
  override fun codeShown(): Boolean = true

  /** The pins QR shown after this device added a new one; or this device's own key QR while it waits to be added. */
  private var showing: String? = null
  /** A new recovery code, shown once until typed back. */
  private var newCode: Enrolment.Rotation? = null

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val log = SusCirclesStore.log(context())
    banners()
    text(line(a, "text"))
    newCode?.let { r ->
      w("recoveryShown")?.let { text(it, true) }
      addCard(listOf(row(R.id.btn_suslikApproversCode, R.drawable.baseline_vpn_key_24, Proto.groupedCode(r.material.typedCode()), w("recoveryTypeBack"), SusMemoryRows.AMBER)))
      return@buildList
    }
    val me = SusApproverKey.keyId()
    if (log?.verified() == true) {
      val rows = log.state().approvers.values.filter { !it.revoked() }.map { ap ->
        // its signed name; the recovery key in the server's words; an unnamed device by its key id
        val name = log.approverName(ap.key) ?: (if (ap.kind == "recovery") w("recoveryCode") else null) ?: ap.key.take(8)
        // provisional (added with the recovery code, 72 h) or suspended (a recovery is removing it), as the answer says
        val st = Circles.approverState(a, ap.key)
        val line = stateLine(st)
        row(R.id.btn_suslikApproversKey, if (ap.kind == "recovery") R.drawable.baseline_vpn_key_24 else R.drawable.baseline_fingerprint_24,
          name, listOfNotNull(line, listOfNotNull(ap.key.take(8), if (ap.key == me) "✓" else null).joinToString(" ")).joinToString("\n"),
          when {
            st?.state == "suspended" -> SusMemoryRows.RED
            st?.state == "provisional" -> SusMemoryRows.AMBER
            ap.key == me -> SusMemoryRows.GREEN
            else -> SusMemoryRows.BLUE
          }, ap)
      }
      w("approvers")?.let { addHeader(it) }
      addCard(rows)
    }
    showing?.let { q ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(qrRow(R.id.btn_suslikApproversQr, q)))
    }
    // a suspended device approves nothing here: adding, removing and recovery are hidden
    if (!mayApprove()) return@buildList
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      w("addDevice")?.let { button(R.id.btn_suslikApproversAdd, R.drawable.xt3000_baseline_qrcode_scan_24, it, SusMemoryRows.GREEN) },
      w("newRecoveryCode")?.let { button(R.id.btn_suslikApproversRotate, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.AMBER) },
      a.optJSONObject("rotation")?.takeIf { it.optBoolean("cancellable") }?.let { w("cancelRotation")?.let { button(R.id.btn_suslikApproversCancel, R.drawable.baseline_cancel_24, it, SusMemoryRows.RED) } },
    ))
  }

  override fun onClick(v: View) {
    val log = SusCirclesStore.log(context())
    when (v.id) {
      R.id.btn_suslikApproversAdd -> addDevice(v)
      R.id.btn_suslikApproversKey -> (payload(v.tag as? ListItem) as? me.jagajaga.suslik.core.circles.Chains.Approver)?.takeIf { it.kind == "hardware" && mayApprove() }?.let { ap ->
        val l = log ?: return
        confirm(l.approverName(ap.key) ?: ap.key.take(8), w("removeDevice") ?: return, R.drawable.baseline_delete_24) { removeDevice(l, ap) }
      }
      R.id.btn_suslikApproversRotate -> askCode(w("recoveryCode") ?: return) { typed -> rotate(typed); true }
      R.id.btn_suslikApproversCancel -> {
        val l = log ?: return
        val seq = answer?.optJSONObject("rotation")?.optLong("seq") ?: return
        signedChange(w("cancelRotation") ?: "", listOf(Circles.change(l, "approvers", "recovery.cancel", "recovery", mapOf("seq" to seq))),
          "POST", Circles.RECOVERY + "/cancel", "recovery", needsServer = true)
      }
      R.id.btn_suslikApproversCode -> {
        val r = newCode ?: return
        askCode(w("recoveryTypeBack") ?: return) { typed ->
          if (!Enrolment.typedBack(r.material.recoveryCode, typed)) return@askCode false
          newCode = null
          rebuild()
          true
        }
      }
    }
  }

  /** "Add a device": the new device's code, scanned from its QR or typed. */
  /** Remove device: signed now and sent at once, never queued (an approver change); offline it is refused. */
  private fun removeDevice(l: me.jagajaga.suslik.core.circles.CircleLog, ap: me.jagajaga.suslik.core.circles.Chains.Approver) {
    signedChange(w("removeDevice") ?: "", listOf(Enrolment.revokeLeaf(l, ap.key)), "DELETE", Circles.APPROVERS + "/" + ap.key, ap.key, needsServer = true)
  }

  /**
   * The demo's capture of Remove device offline: this phone's own key removed once the page is up and the demo's
   * network is down (the app's own offline check: refused before anything is signed). False until the page has its answer.
   */
  /** The demo's captures: the page has its answer and the replayed log (what the phone keeps for an offline open). */
  fun demoLoaded(): Boolean = answer != null && SusCirclesStore.log(context())?.verified() == true

  fun demoRemoveOffline(): Boolean {
    val l = SusCirclesStore.log(context()) ?: return false
    if (answer == null) return false
    val ap = l.state().approvers.values.firstOrNull { it.kind == "hardware" } ?: return false
    me.jagajaga.suslik.settings.SusDemo.setNet(context(), "offline")
    removeDevice(l, ap)
    return true
  }

  private fun addDevice(v: View) {
    val options = listOfNotNull(w("scan")?.let { it to { SusQr.scan(this, v) { text -> addCode(text) } } },
      w("typeCode")?.let { it to { askCode(it) { typed -> runCatching { Enrolment.parseDeviceCode(typed) }.isSuccess.also { ok -> if (ok) addCode(typed) } } } })
    if (options.size == 1) options[0].second() else if (options.isNotEmpty()) choose(options.map { it.first }) { i -> options[i].second() }
  }

  /**
   * The enrolled device's side of the relay (PROTOCOL.md §14): the new device's pending entry, its mac checked under the
   * code; both key fingerprints shown to compare; approver.add signed with the audit key sealed to the new device; then
   * the pins posted back under the same code.
   */
  private fun addCode(text: String) {
    val log = SusCirclesStore.log(context()) ?: return
    val secret = runCatching { Enrolment.parseDeviceCode(text) }.getOrNull() ?: return
    SusCirclesStore.send(tdlib, "GET", Circles.APPROVERS + "/pending", null, null) { json, e ->
      val p = json?.let { runCatching { JSONObject(it).optJSONObject("pending") }.getOrNull() } ?: return@send refusedWrite(e)
      val pub = p.optString("pub")
      val agree = p.optString("agree_pub").takeIf { it.isNotEmpty() && p.opt("agree_pub") is String }
      if (!Enrolment.macOk(Enrolment.pendingMac(secret, pub, agree), p.optString("mac")) || runCatching { Proto.loadPub(pub) }.isFailure) {
        return@send UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
      }
      // the digest's questions and the history are sealed to the audit key: a device that could not be given it is not added
      // (one below Android 12 has no key to give it under; this phone has none to give)
      val seed = SusApproverKey.auditSeed(context())
      if (agree == null || seed == null) return@send UI.showToast(w("cannotConfirm") ?: cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
      val fp = Proto.shortFingerprint(Proto.hx(Proto.unb64u(pub)))
      confirm(fp, w("addDevice") ?: return@send, R.drawable.baseline_fingerprint_24) {
        val wrap = runCatching { Enrolment.auditWrap(agree, listOf(seed)) }.getOrNull()
          ?: return@confirm UI.showToast(w("cannotConfirm") ?: cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
        signedChange(w("addDevice") ?: "", listOf(Enrolment.addLeaf(log, pub, wrap)), "POST", Circles.APPROVERS, Proto.keyId(pub), needsServer = true) {
          val pins = mapOf<String, Any>("fingerprint" to log.pinned)
          val body = JSONObject().put("pins", JSONObject(pins)).put("mac", Enrolment.pinsMac(secret, pins)).toString()
          SusCirclesStore.send(tdlib, "POST", Circles.APPROVERS + "/pending/pins", body, java.util.UUID.randomUUID().toString()) { _, _ -> }
          showing = Enrolment.pinsQr(log.pinned)
          load()
        }
      }
    }
  }

  /**
   * "New recovery code": the current code opens the blob (Argon2id, off the main thread), its recovery approver key
   * signs recovery.rotate (no biometric: that key lives only in the blob), and the new code is shown once.
   */
  private fun rotate(typed: String) {
    val log = SusCirclesStore.log(context()) ?: return
    val code = runCatching { Proto.untypedCode(typed) }.getOrNull() ?: return
    SusCirclesStore.send(tdlib, "GET", Circles.RECOVERY, null, null) { json, e ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send refusedWrite(e)
      Thread {
        val result = runCatching {
          val blobBytes = Proto.unb64u(o.getString("blob"))
          val st = log.state()
          val contents = Enrolment.current(code, blobBytes, st, System.currentTimeMillis())
          val r = Enrolment.rotation(log, contents.auditSeeds)
          val recoveryKey = Proto.privFromScalar(contents.recoveryApprover)
          val recId = Proto.keyId(Proto.pubOfScalar(contents.recoveryApprover))
          // signed now, and again for its one retry at the server's time or the current heads (SusCirclesStore.sendAtOnce)
          var ctr = log.maxCounter(recId)                  // a new counter for each signature, the retry's too
          val signAt = { ts: Long ->
            val prepared = Circles.prepare(log, "recovery.rotate", recId, ++ctr, listOf(r.leaf), ts)
            Circles.body(prepared.signed(Proto.unb64u(Proto.signRaw(recoveryKey, prepared.message))), mapOf<String, Any>("blob" to Proto.b64u(r.material.blobBytes)))
          }
          Triple(r, signAt, signAt(System.currentTimeMillis()))
        }
        UI.post {
          if (isDestroyed) return@post
          val (r, signAt, body) = result.getOrNull() ?: return@post UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
          SusCirclesStore.sendAtOnce(tdlib, "POST", Circles.RECOVERY + "/rotate", body, signAt, { k -> SusCirclesStore.refresh(context(), tdlib, k) },
            { runCatching { Circles.heads(log) }.getOrNull() }, false, false) { ok, err ->
            if (ok == null) return@sendAtOnce refusedWrite(err)
            SusApproverKey.keepAuditSeed(context(), r.material.auditSeed)
            newCode = r
            rebuild()
          }
        }
      }.start()
    }
  }

  /** A device's state line: line.approver.provisional / .suspended with the day it ends, or null when it is active. */
  private fun stateLine(st: Circles.ApproverState?): String? {
    if (st == null) return null
    val word = when (st.state) {
      "provisional" -> "line.approver.provisional"
      "suspended" -> "line.approver.suspended"
      else -> return null
    }
    return if (st.until > 0) w(word, "date" to When.day(st.until / 1000)) else w(word)
  }

  override fun load() = loadWithLog(Circles.APPROVERS) { a -> SusCirclesStore.keepApprovers(context(), a) }

  companion object {
    /** Recovery's derivation cost, for the code's screen (its wording is the server's). */
    const val ARGON_MIB = Recovery.M_KIB / 1024
  }
}
