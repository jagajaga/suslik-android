/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.core.circles.AuditKeys
import me.jagajaga.suslik.core.circles.Chains
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Dcbor
import me.jagajaga.suslik.core.circles.Enrolment
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.Recovery
import me.jagajaga.suslik.core.circles.SignIns
import me.jagajaga.suslik.core.circles.Signing
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusDevicesController
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusChipsView
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Settings ▸ Circles ▸ Approving devices and the recovery code (docs/CIRCLES.md §8.2): every approver key the verified
 * chain holds (this device marked), adding a device both ways (scan the new device's QR here, or show this device's
 * own QR for an enrolled one to scan, then take the pins from it, never from the server), removing one (also on the
 * direct path), and "New recovery code", which needs the current code: it derives the old recovery approver key,
 * makes a new code, recovery key, audit key and blob, shows the new code, and only once he has typed it back signs
 * recovery.rotate with the OLD recovery key: before that nothing is sent and the old code stays the one that works.
 * Each of them sets a new audit key or gives the ones there are, wrapped for exactly the devices that go on ([AuditKeys]).
 */
// feature: approvers.manage, approvers.recovery
class SusApproversController(context: Context, tdlib: Tdlib) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikApprovers
  override fun codeShown(): Boolean = true
  /** What the Safety row that opens it says (Circles settings, design 16), not the server's older title. */
  override fun getName(): CharSequence = said("settings.devices") ?: super.getName()

  /** The pins QR shown after this device added a new one; or this device's own key QR while it waits to be added. */
  private var showing: String? = null
  /** A new recovery code, shown until he says he saved it (never typed back) and the rotation that makes it the one is taken. */
  private var newCode: Rotating? = null
  /** The devices the page shows now: one that came since is named before he signs a change of them. */
  private var shown: Set<String> = emptySet()

  /**
   * A rotation made but not sent: [signAt] signs it with the old recovery key, at a time, with a new counter each time and
   * its wraps made for the devices there are then. [left]: the devices whose key is not at hand, which get none.
   */
  private class Rotating(val made: Enrolment.Rotation, val left: List<String>, val signAt: (Long) -> String) {
    var sending = false
    /** His own tick, "I saved it somewhere safe" (design 05, as at set-up). */
    var saved = false
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val log = SusCirclesStore.log(context())
    banners()
    newCode?.let { r ->
      // the set-up's own page for a code (design 05): Copy copies it, his tick, nothing typed back, and no old red line
      addRecoveryCode(R.id.btn_suslikApproversCode, R.id.btn_suslikApproversSaved, R.id.btn_suslikApproversContinue, Proto.groupedCode(r.made.material.typedCode()), r.saved,
        r.left.mapNotNull { d -> w("audit_key.left_out", "device" to deviceName(log, d)) })
      return@buildList
    }
    text(line(a, "text"))
    val me = SusApproverKey.keyId()
    if (log?.verified() == true) {
      val listed = log.state().approvers.values.filter { !it.revoked() }
      shown = listed.mapTo(HashSet()) { it.key }
      val rows = listed.flatMap { ap ->
        // its signed name; the recovery key in the server's words; an unnamed device by its key id
        val name = if (ap.kind == "recovery") log.approverName(ap.key) ?: w("recoveryCode") ?: ap.key.take(8) else deviceName(log, ap.key)
        // provisional (added with the recovery code, 72 h) or suspended (a recovery is removing it), as the answer says
        val st = Circles.approverState(a, ap.key)
        val line = stateLine(st)
        val keep = if (me != null && mayApprove()) Chains.stoppableRemoval(log.state(), ap.key, me, System.currentTimeMillis()) else null
        listOfNotNull(row(R.id.btn_suslikApproversKey, if (ap.kind == "recovery") R.drawable.baseline_vpn_key_24 else R.drawable.baseline_fingerprint_24,
          name, listOfNotNull(line, listOfNotNull(ap.key.take(8), if (ap.key == me) "✓" else null).joinToString(" ")).joinToString("\n"),
          when {
            st?.state == "suspended" -> SusMemoryRows.RED
            st?.state == "provisional" -> SusMemoryRows.AMBER
            ap.key == me -> SusMemoryRows.GREEN
            else -> SusMemoryRows.BLUE
          }, ap), keep?.let { seq ->
            said("keepDevice")?.let { chipsRow(R.id.btn_suslikApproversKeep, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_check_24, it) to { keepDevice(it, seq) }))) }
          })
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

  /** The demo's capture (SusDemoLinks approversNewCode): the page as New recovery code leaves it, the code not yet saved. */
  fun demoNewCode(): Boolean {
    val log = SusCirclesStore.log(context()) ?: return false
    if (answer == null) return false
    newCode = Rotating(me.jagajaga.suslik.core.circles.DemoCircles.newCode(log), emptyList()) { throw IllegalStateException() } // the demo sends nothing
    rebuild()
    return true
  }

  override fun onClick(v: View) {
    val log = SusCirclesStore.log(context())
    when (v.id) {
      R.id.btn_suslikApproversAdd -> addDevice(v)
      R.id.btn_suslikApproversKey -> (payload(v.tag as? ListItem) as? Chains.Approver)?.takeIf { it.kind == "hardware" && mayApprove() }?.let { ap ->
        val l = log ?: return
        val seen = shown
        confirm(deviceName(l, ap.key), w("removeDevice") ?: return, R.drawable.baseline_delete_24) { removeDevice(ap, seen) }
      }
      R.id.btn_suslikApproversRotate -> askCode(w("recoveryCode") ?: return) { typed -> rotate(typed); true }
      R.id.btn_suslikApproversCancel -> {
        val seq = answer?.optJSONObject("rotation")?.optLong("seq") ?: return
        val seed = newAuditSeed()
        approverChange(w("cancelRotation") ?: "", "recovery.cancel", mapOf("seq" to seq), "POST", Circles.RECOVERY + "/cancel", "recovery") { l, agree, now ->
          AuditKeys.cancel(l, seq, agree, SusCirclesStore.auditSeeds(context()), seed, now)
        }
      }
      R.id.btn_suslikApproversSaved -> {
        val r = newCode ?: return
        r.saved = !r.saved
        rebuild()
      }
      R.id.btn_suslikApproversContinue -> newCode?.takeIf { it.saved }?.let { send(it) }
    }
  }

  private fun deviceName(l: CircleLog?, key: String) = l?.approverName(key) ?: key.take(8)

  /** A new audit key's seed, kept before the change that sets it is signed ([SusCirclesStore.keepAuditSeed]). */
  private fun newAuditSeed(): ByteArray = Proto.random(32).also { SusCirclesStore.keepAuditSeed(context(), it) }

  private var changing = false

  /**
   * Signs an approvers change with the wraps it carries and sends it at once, never queued: [make] wraps for the devices
   * the log has, with their keys as far as they are known ([op] on [what] says for whom). It is made again for its retry,
   * since a device can come or go meanwhile. A device left without the new key is named in the lines he reads, and so is
   * one that came after the page showed him [seen]: it stays, and gets the new key too.
   */
  private fun approverChange(
    title: String, op: String, what: Map<String, Any>, method: String, path: String, about: String, done: () -> Unit = { load() }, seen: Set<String> = shown,
    make: (CircleLog, Map<String, String>, Long) -> AuditKeys.Change,
  ) {
    if (changing) return
    val remake = SusCirclesStore.Remake { again, nowMs, ready ->
      val l = SusCirclesStore.log(context())
      val st = l?.state()
      if (st == null) ready(Result.failure(IllegalStateException()))
      else SusCirclesStore.agreePubs(context(), tdlib, st.wrapDevices(op, what, "", nowMs), again) { agree ->
        ready(runCatching { make(l, agree, nowMs).let { SusCirclesStore.signing(context(), answer).change(op, listOf(it.leaf), it.beside, Signing.Beside().devices(seen)) } })
      }
    }
    changing = true
    remake.make(false, System.currentTimeMillis()) { a ->
      changing = false
      val first = a.getOrNull()
      when {
        isDestroyed -> {}
        first == null -> SusCirclesStore.sayRefused(context(), a.exceptionOrNull() as? RuntimeException ?: IllegalStateException())
        else -> signed(title, method, path, about, needsServer = true, remake = remake, done = { done() }) { first }
      }
    }
  }

  /** Remove device: signed now and sent at once, never queued (an approver change); offline it is refused. */
  private fun removeDevice(ap: Chains.Approver, seen: Set<String> = shown) {
    val seed = newAuditSeed()
    val here = ap.key == SusApproverKey.keyId()
    approverChange(w("removeDevice") ?: "", "approver.revoke", mapOf("key" to ap.key), "DELETE", Circles.APPROVERS + "/" + ap.key, ap.key, done = { load(); offerSignOut(here) }, seen = seen) { l, agree, now ->
      AuditKeys.revoke(l, ap.key, agree, SusCirclesStore.auditSeeds(context()), seed, now)
    }
  }

  /**
   * A removed device approves nothing any more and is still signed in, so he is asked about that at once. Nothing says
   * which sign-in is that device's: he picks it in Settings ▸ Devices. This phone ([here]) signs out on the spot.
   */
  private fun offerSignOut(here: Boolean) {
    if (here) {
      // the demo has no account to sign out of: it asks all the same, for its captures
      confirm(said("device.signOutHere") ?: return, said("asker.sign_out") ?: return, R.drawable.baseline_logout_24) { if (!SusDemo.isActive) tdlib.signOut() }
      return
    }
    SusCirclesStore.send(tdlib, "GET", "/api/v1/devices", null, null) { json, _ ->
      if (isDestroyed || !SignIns.others(json)) return@send
      showOptions(said("device.signOutRemoved") ?: return@send, intArrayOf(R.id.btn_suslikDevices, R.id.btn_cancel),
        arrayOf(said("device.signOutChoose") ?: return@send, said("cancel") ?: return@send), intArrayOf(ViewController.OptionColor.NORMAL, ViewController.OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_devices_other_24, R.drawable.baseline_cancel_24)) { _, id ->
        if (id == R.id.btn_suslikDevices) navigateTo(SusDevicesController(context(), tdlib))
        true
      }
    }
  }

  /**
   * Stops a removal the recovery code began: the device signs again and gets the audit keys it missed. No new one is
   * set. Signed now and sent at once, as [removeDevice].
   */
  // feature: approvers.recovery
  private fun keepDevice(title: String, seq: Long) =
    approverChange(title, "recovery.cancel", mapOf("seq" to seq), "POST", Circles.RECOVERY + "/cancel", "recovery") { l, agree, now ->
      AuditKeys.cancel(l, seq, agree, SusCirclesStore.auditSeeds(context()), ByteArray(0), now)
    }

  /** The demo's captures: the page has its answer and the replayed log (what the phone keeps for an offline open). */
  fun demoLoaded(): Boolean = answer != null && SusCirclesStore.log(context())?.verified() == true

  /**
   * The demo's capture of Remove device offline: this phone's own key removed once the page is up and the demo's
   * network is down (the app's own offline check: refused before anything is signed). False until the page has its answer.
   */
  fun demoRemoveOffline(): Boolean {
    val l = SusCirclesStore.log(context()) ?: return false
    if (answer == null) return false
    val ap = l.state().approvers.values.firstOrNull { it.kind == "hardware" } ?: return false
    SusDemo.setNet(context(), "offline")
    removeDevice(ap)
    return true
  }

  /** The demo captures (demo-circles-open-signOut, -signOutHere): the question a removal ends with, as [removeDevice] asks it. */
  fun demoSignOut(here: Boolean) = offerSignOut(here)

  /** "Add a device": the new device's code, scanned from its QR or typed. */
  private fun addDevice(v: View) {
    val options = listOfNotNull(w("scan")?.let { it to { SusQr.scan(this, v) { text -> addCode(text) } } },
      cw.said("device.typeCode")?.let { it to { askCode(it) { typed -> runCatching { Enrolment.parseDeviceCode(typed) }.isSuccess.also { ok -> if (ok) addCode(typed) } } } })
    if (options.size == 1) options[0].second() else if (options.isNotEmpty()) choose(options.map { it.first }) { i -> options[i].second() }
  }

  /**
   * The enrolled device's side of the relay (PROTOCOL.md §14): the new device's pending entry, its mac checked under the
   * code; both key fingerprints shown to compare; approver.add signed with every audit key sealed to the new device; then
   * the pins posted back under the same code. A device the chain has already (it was added, and its app closed before the
   * pins came) gets the pins alone: the chain takes a key once.
   */
  private fun addCode(text: String) {
    val log = SusCirclesStore.log(context()) ?: return
    val secret = runCatching { Enrolment.parseDeviceCode(text) }.getOrNull() ?: return
    SusCirclesStore.send(tdlib, "GET", Circles.APPROVERS + "/pending", null, null) { json, e ->
      val p = json?.let { runCatching { JSONObject(it).optJSONObject("pending") }.getOrNull() } ?: return@send refusedWrite(e)
      val pub = p.optString("pub")
      val agree = p.optString("agree_pub")
      if (!Enrolment.macOk(Enrolment.pendingMac(secret, pub, agree), p.optString("mac")) || runCatching { Proto.loadPub(pub) }.isFailure) {
        return@send UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
      }
      val added = {
        val pins = mapOf<String, Any>("fingerprint" to log.pinned)
        val body = JSONObject().put("pins", JSONObject(pins)).put("mac", Enrolment.pinsMac(secret, pins)).toString()
        SusCirclesStore.send(tdlib, "POST", Circles.APPROVERS + "/pending/pins", body, java.util.UUID.randomUUID().toString()) { _, _ -> }
        showing = Enrolment.pinsQr(log.pinned)
        load()
      }
      if (Enrolment.onChain(log.state(), pub)) return@send added()
      // the digest's questions and the history are sealed to the audit key: a device that could not be given it is not added
      val seeds = SusCirclesStore.auditSeeds(context())
      if (seeds.isEmpty() || SusCirclesStore.keyMissing(context())) return@send UI.showToast(w("audit_key.missing") ?: cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
      val fp = Proto.shortFingerprint(Proto.hx(Proto.unb64u(pub)))
      confirm(fp, w("addDevice") ?: return@send, R.drawable.baseline_fingerprint_24) {
        val key = Proto.keyId(pub)
        approverChange(w("addDevice") ?: "", "approver.add", mapOf("key" to key), "POST", Circles.APPROVERS, key, added) { l, _, _ ->
          AuditKeys.add(l, pub, agree, SusCirclesStore.auditSeeds(context()))
        }
      }
    }
  }

  /**
   * "New recovery code": the current code opens the blob (Argon2id, off the main thread) and gives its recovery approver
   * key, the new keys are made, and the new code is shown. Nothing is signed or sent yet ([send]).
   */
  private fun rotate(typed: String) {
    val log = SusCirclesStore.log(context()) ?: return
    val code = runCatching { Proto.untypedCode(typed) }.getOrNull() ?: return
    SusCirclesStore.send(tdlib, "GET", Circles.RECOVERY, null, null) { json, e ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send refusedWrite(e)
      val need = log.state().wrapDevices("recovery.rotate", emptyMap(), "", System.currentTimeMillis())
      SusCirclesStore.agreePubs(context(), tdlib, need, false) { if (!isDestroyed) makeCode(log, code, o) }
    }
  }

  /** [rotate] with the recovery answer [o], and the devices' keys read as far as they can be. */
  private fun makeCode(log: CircleLog, code: ByteArray, o: JSONObject) {
    val held = SusCirclesStore.auditSeeds(context())
    val agree = { SusCirclesStore.agreePubs(context()) }
    Thread {
      val result = runCatching {
        val blobBytes = Proto.unb64u(o.getString("blob"))
        val st = log.state()
        val contents = Enrolment.current(code, blobBytes, st, System.currentTimeMillis())
        val recoveryKey = Proto.privFromScalar(contents.recoveryApprover)
        val recId = Proto.keyId(Proto.pubOfScalar(contents.recoveryApprover))
        // the new code opens every audit key the old one did, and those this device was given
        val seeds = AuditKeys.recovered(st, contents, o.optJSONArray("audit_wraps")) + held
        val r = Enrolment.rotation(log, seeds, recId, agree(), System.currentTimeMillis())
        val left = st.wrapDevices("recovery.rotate", emptyMap(), recId, System.currentTimeMillis()) - agree().keys
        // signed now, and again for its one retry at the server's time or the current heads (SusCirclesStore.sendAtOnce)
        var ctr = log.maxCounter(recId)                  // a new counter for each signature, the retry's too
        val signAt = { ts: Long ->
          val now = Enrolment.again(r.material, log, seeds + SusCirclesStore.auditSeeds(context()), recId, agree(), ts)
          val prepared = Circles.prepare(log, "recovery.rotate", recId, ++ctr, listOf(now.change.leaf), ts)
          Circles.body(prepared.signed(Proto.unb64u(Proto.signRaw(recoveryKey, prepared.message))), now.beside())
        }
        Rotating(r, left.toList(), signAt)
      }
      UI.post {
        if (isDestroyed) return@post
        newCode = result.getOrNull() ?: return@post UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
        rebuild()
      }
    }.start()
  }

  /**
   * He typed the new code back: the rotation is signed by the old recovery key (no biometric: that key lives only in the
   * blob) and sent. Refused, the new code is worth nothing and goes off the screen. With no answer it stays, to be typed
   * again: the log says whether the rotation was taken after all.
   */
  private fun send(r: Rotating) {
    if (r.sending) return
    val log = SusCirclesStore.log(context()) ?: return
    val body = runCatching { r.signAt(System.currentTimeMillis()) }.getOrNull() ?: return UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
    r.sending = true
    // the audit key it sets is this device's to keep, whatever becomes of the answer
    SusCirclesStore.keepAuditSeed(context(), r.made.material.auditSeed)
    val replay = { again: Boolean, k: (Boolean) -> Unit ->
      SusCirclesStore.refresh(context(), tdlib) { ok -> if (ok && again) SusCirclesStore.agreePubs(context(), tdlib, emptySet(), true) { k(true) } else k(ok) }
    }
    SusCirclesStore.sendAtOnce(tdlib, "POST", Circles.RECOVERY + "/rotate", body, r.signAt, replay, { runCatching { Circles.heads(log) }.getOrNull() }) { ok, err ->
      if (ok != null) return@sendAtOnce rotated()
      SusCirclesStore.refresh(context(), tdlib) {
        r.sending = false
        if (Enrolment.taken(r.made, log.state())) return@refresh rotated()
        if (isDestroyed) return@refresh
        if (Circles.refuses(err)) newCode = null
        rebuild()
        refusedWrite(err)
      }
    }
  }

  private fun rotated() {
    if (isDestroyed) return
    newCode = null
    rebuild()
    load()
  }

  override fun destroy() {
    super.destroy()
    newCode = null   // the code and the keys behind it are never kept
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
