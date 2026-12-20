/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Dcbor
import me.jagajaga.suslik.core.circles.Enrolment
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.SetUp
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusTextBlock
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
 * the genesis once the server's fingerprint is its own. The recovery code is never typed back: a Copy chip, then his
 * tick that he saved it somewhere safe ([SetUp.saved]; design 05, decision D3).
 *
 * [oneTap]: "Turn on circles" (design 02, suslik#248's app path), where his tap on the start page was his trust and
 * nothing is scanned, typed or compared. Three steps, each named in the header: 1 the recovery code (05), 2 his Suslik
 * saving the set-up (03: its lines ticked only once they happened, "saving" only while that request or the wait for it
 * is open), 3 how people see him (06, [SusOwnerHomeController]). The code comes before the save, not after it as the
 * mockups drew it: the genesis holds the blob the code opens, and a code lost before he saved it could then only be
 * replaced on the server's terminal. Which step it is at, and what a terminal code that ran out, a
 * refusal, a lost answer or a restart of the app changes, is core's [SetUp]; this page shows it. Also: this device as a
 * new approver of an enrolled server (its own QR, then the pins from the enrolled device), and recovery with the code.
 */
// feature: approvers.manage, approvers.recovery
class SusCirclesEnrolController(context: Context, tdlib: Tdlib, private val oneTap: Boolean = false, private val demo: String? = null) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCirclesEnrol
  override fun codeShown(): Boolean = true

  /** The one tap trusts the server's keys once, by itself; keys that change after that ask him again ([SetUp.Step.TOFU]). */
  private var trustTaken = false
  /** His tick: he saved the recovery code somewhere safe. Continue does nothing without it. */
  private var savedIt = false
  /** The account this phone is signed in as (GET /api/v1/me), for the first line of step 2. */
  private var account: String? = null

  // ---------------------------------------------------------------- the one tap's header: which of the three steps

  private var headerCell: org.thunderdog.challegram.navigation.DoubleHeaderView? = null

  override fun getCustomHeaderCell(): View? = if (!oneTap) null else headerCell ?: org.thunderdog.challegram.navigation.DoubleHeaderView(context()).also {
    it.setThemedTextColor(this)
    it.initWithMargin(org.thunderdog.challegram.tool.Screen.dp(16f), true)
    headerCell = it
    header()
  }

  /** Step 2 once the code is saved and his Suslik has (or is getting) the set-up; step 1 until then. */
  private fun saving(): Boolean = setUp.step() in setOf(SetUp.Step.READY, SetUp.Step.SENT, SetUp.Step.DONE)

  private fun header() {
    val h = headerCell ?: return
    h.setTitle(said(if (saving()) "setup.turning" else "setup.title").orEmpty())
    h.setSubtitle(said("setup.step", "n" to (if (saving()) "2" else "1"), "total" to "3").orEmpty())
  }

  /** The first set-up on this device: where it is, and what it needs next. */
  private val setUp = SetUp(object : SetUp.Keep {
    override fun read(): String? = kept(context()).getString(KEPT, null)
    override fun write(json: String?): Boolean = kept(context()).edit().putString(KEPT, json).commit()
    override fun auditSeed(seed: ByteArray): Boolean = SusCirclesStore.keepAuditSeed(context(), seed)
  }, System.currentTimeMillis())
  /** Something of it is on its way (the keys being made, an answer): nothing else is started meanwhile. */
  private var busy = false
  /** The recovery code is being worked through: Argon2id and up to three requests. */
  private var recovering = false
  private val poll = Runnable { if (!isDestroyed && setUp.step() == SetUp.Step.SENT) look() }
  /** This device as a new approver: the one-time secret it shows (PROTOCOL.md §14). */
  private var deviceSecret: ByteArray? = null
  private val pinsPoll = Runnable { if (!isDestroyed && deviceSecret != null) pollPins() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (answer == null) return@buildList
    deviceSecret?.let { secret ->
      val code = Proto.groupedCode(Proto.typedCode(secret))
      addCard(listOfNotNull(qrRow(R.id.btn_suslikEnrolQr, Enrolment.deviceQr(secret)),
        textBlock(R.id.btn_suslikEnrolDeviceCode, null, Proto.codeLines(code),
          SusApproverKey.publicKey()?.let { Proto.shortFingerprint(Proto.hx(Proto.unb64u(it))) }, wide = true, style = SusTextBlock.Style.CODE),
        copyRow(code, secret = true)))
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOfNotNull(w("scan")?.let { button(R.id.btn_suslikEnrolScanPins, R.drawable.xt3000_baseline_qrcode_scan_24, it, SusMemoryRows.GREEN) }))
      return@buildList
    }
    val g = setUp.genesis()
    val state = g.optString("state")
    header()
    if (oneTap && oneTapRows()) return@buildList
    if (recovering || busy && setUp.step() in setOf(SetUp.Step.MAKING, SetUp.Step.PAPER, SetUp.Step.READY)) {
      add(ListItem(ListItem.TYPE_PROGRESS))
      return@buildList
    }
    when (setUp.step()) {
      SetUp.Step.START, SetUp.Step.ENDED -> {
        text(if (setUp.codeEnded()) cw.get("genesis.codeEnded") else line(g, "text"))
        if (setUp.hasCode() && state != "done") text(cw.get("genesis.sameRecovery"))
        val rows = ArrayList<ListItem>()
        // what he sees may be a run that is over: the code he scans is checked against the state as it is then
        if (if (g.optString("path") == "app") state == "waiting" else state != "done") {
          w("scan")?.let { rows += button(R.id.btn_suslikEnrolScan, R.drawable.xt3000_baseline_qrcode_scan_24, it, SusMemoryRows.GREEN) }
          cw.get("genesis.typeCode")?.let { rows += button(R.id.btn_suslikEnrolType, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.BLUE) }
        }
        if (state == "done" || !setUp.hasCode() && SusCirclesStore.pinned(context()) == null) {
          w("addDevice")?.let { rows += button(R.id.btn_suslikEnrolNewDevice, R.drawable.baseline_fingerprint_24, it, SusMemoryRows.PURPLE) }
          w("recover")?.let { rows += button(R.id.btn_suslikEnrolRecover, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.AMBER) }
        }
        addCard(rows)
      }
      SetUp.Step.UPDATE_SERVER -> text(cw.get("genesis.updateServer"), true)
      SetUp.Step.UPDATE_APP -> text(cw.get("genesis.updateApp"), true)
      SetUp.Step.TOFU -> {
        addCard(listOf(textBlock(R.id.btn_suslikEnrolTofu, null, cw.get("tofu.title").orEmpty(), cw.get("tofu.text"), wide = true, style = SusTextBlock.Style.HEADING)))
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        addCard(listOfNotNull(
          cw.get("tofu.continue")?.let { button(R.id.btn_suslikEnrolTofuContinue, R.drawable.baseline_check_24, it, SusMemoryRows.AMBER) },
          cw.get("tofu.terminal")?.let { button(R.id.btn_suslikEnrolTofuTerminal, R.drawable.baseline_cancel_24, it, SusMemoryRows.BLUE) },
        ))
      }
      SetUp.Step.PAPER -> {
        addCard(listOfNotNull(
          cw.get("genesis.typeWritten")?.let { button(R.id.btn_suslikEnrolPaper, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.GREEN) },
          cw.get("genesis.makeNew")?.let { row(R.id.btn_suslikEnrolMakeNew, R.drawable.baseline_autorenew_24, it, cw.get("genesis.oldVoid"), SusMemoryRows.AMBER) },
        ))
      }
      SetUp.Step.CODE -> codeRows()
      // what he typed is right and the server has not got it yet: one tap sends it, with nothing to type again
      SetUp.Step.READY -> addCard(listOfNotNull(w("send")?.let { button(R.id.btn_suslikEnrolSend, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN) }))
      SetUp.Step.SENT -> {
        val fp = Proto.shortFingerprint(setUp.fingerprint().orEmpty())
        addCard(listOfNotNull(textBlock(R.id.btn_suslikEnrolFingerprint, cw.get("genesis.compare"), fp, wide = true, style = SusTextBlock.Style.CODE),
          copyRow(fp, secret = false)))
        text(line(g, "text"))
      }
      SetUp.Step.DONE -> text(line(g, "text"))
      SetUp.Step.MAKING -> {}
    }
  }

  /**
   * Design 05: the recovery code, shown once, with its Copy chip, what a copy does, his tick and Continue, which acts
   * only once he ticked. The code is drawn as it is copied (its groups of five, three to a line).
   */
  private fun MutableList<ListItem>.codeRows() {
    val code = Proto.groupedCode(setUp.code().orEmpty())
    if (code.isEmpty()) return
    said("recovery.title")?.let { addHeader(it) }
    text(said("recovery.text"))
    addCodeCard(R.id.btn_suslikEnrolCode, said("recovery.label"), code, said = cw.get("recoveryCopied"))
    text(said("recovery.clipboard"))
    addSavedRows(R.id.btn_suslikEnrolSaved, R.id.btn_suslikEnrolContinue, savedIt)
  }

  /**
   * The one tap's own pages, true when it drew one: the code (step 1), his Suslik saving it (step 2), and while the
   * keys are made or his trust is taken, the app's progress row. Anything else (someone set circles up first, an update
   * needed, keys that changed) is the set-up page's own.
   */
  private fun MutableList<ListItem>.oneTapRows(): Boolean {
    when (setUp.step()) {
      SetUp.Step.TOFU -> if (trustTaken && !busy) return false
      // the keys and the code take a while (the code's key is costly on purpose): said, turning while it runs
      SetUp.Step.MAKING -> if (busy) {
        said("setup.key.making")?.let { addCard(listOf(textBlock(R.id.btn_suslikEnrolStep, null, it, said("setup.key.note"), step = SusTextBlock.Step.BUSY))) }
        return true
      }
      SetUp.Step.PAPER -> if (!busy) {
        // a code made before the app was closed and never sent: never typed back, so a new one, and the old one is void
        addCard(listOfNotNull(cw.get("genesis.makeNew")?.let { row(R.id.btn_suslikEnrolMakeNew, R.drawable.baseline_autorenew_24, it, cw.get("genesis.oldVoid"), SusMemoryRows.AMBER) }))
        return true
      }
      SetUp.Step.CODE -> return true.also { codeRows() }
      SetUp.Step.READY, SetUp.Step.SENT, SetUp.Step.DONE -> return true.also { turningRows() }
      else -> return false
    }
    add(ListItem(ListItem.TYPE_PROGRESS))
    return true
  }

  /**
   * Design 03: what has happened, ticked, and his Suslik saving the set-up, turning only while the request is open or
   * the server says it is still being read ([SetUp.Step.SENT]); a save that did not go says so, with Try again.
   */
  private fun MutableList<ListItem>.turningRows() {
    val going = busy || setUp.step() == SetUp.Step.SENT
    val keyMade = SusApproverKey.keyId() != null
    val done = SetUp.Step.DONE == setUp.step()
    addCard(listOfNotNull(
      (account?.let { said("setup.signedInAs", "account" to it) } ?: said("setup.signedIn"))?.let {
        textBlock(R.id.btn_suslikEnrolStep, null, it, said("setup.signedIn.note"), step = SusTextBlock.Step.DONE, number = 1)
      },
      said(if (keyMade) "setup.key" else "setup.key.making")?.let {
        textBlock(R.id.btn_suslikEnrolStep, null, it, said("setup.key.note"), step = if (keyMade) SusTextBlock.Step.DONE else SusTextBlock.Step.BUSY, number = 2)
      },
      when {
        done -> said("setup.saved")?.let { textBlock(R.id.btn_suslikEnrolStep, null, it, step = SusTextBlock.Step.DONE, number = 3) }
        going -> said("setup.saving")?.let { textBlock(R.id.btn_suslikEnrolStep, null, it, said("setup.saving.note"), step = SusTextBlock.Step.BUSY, number = 3) }
        else -> said("setup.notSaved")?.let { textBlock(R.id.btn_suslikEnrolStep, null, it, said("setup.notSaved.note"), step = SusTextBlock.Step.NOW, number = 3) }
      },
    ))
    if (!going && !done) said("setup.tryAgain")?.let { addCard(listOf(button(R.id.btn_suslikEnrolSend, R.drawable.baseline_autorenew_24, it, SusMemoryRows.GREEN))) }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikEnrolSaved -> {
        savedIt = !savedIt
        rebuild()
      }
      R.id.btn_suslikEnrolContinue -> if (savedIt && setUp.saved()) next()
      R.id.btn_suslikEnrolScan -> SusQr.scan(this, v) { text -> took(text) }
      R.id.btn_suslikEnrolType -> askCode(cw.get("genesis.typeCode") ?: return) { typed -> runCatching { Enrolment.parse(typed) }.isSuccess.also { ok -> if (ok) took(typed) } }
      R.id.btn_suslikEnrolTofuContinue -> fresh { setUp.trust() }
      R.id.btn_suslikEnrolTofuTerminal -> { setUp.decline(); rebuild() }
      R.id.btn_suslikEnrolPaper -> askCode(cw.get("genesis.typeWritten") ?: return) { typed -> runCatching { Proto.untypedCode(typed) }.isSuccess.also { ok -> if (ok) fromPaper(typed) } }
      R.id.btn_suslikEnrolMakeNew -> fresh { setUp.makeNew() }
      R.id.btn_suslikEnrolSend -> next()
      R.id.btn_suslikEnrolNewDevice -> newDevice()
      R.id.btn_suslikEnrolScanPins -> SusQr.scan(this, v) { text -> pins(text) }
      R.id.btn_suslikEnrolRecover -> askCode(w("recover") ?: return) { typed -> recover(typed); true }
    }
  }

  // ---------------------------------------------------------------- the first set-up

  /** Shows the step it is at, and does what that step needs of this phone. */
  private fun next() {
    if (setUp.takeMismatch()) UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
    UI.removePendingRunnable(poll)
    when (setUp.step()) {
      // the one tap: his tap on the start page was his trust, once; keys that change after it ask him again
      SetUp.Step.TOFU -> if (oneTap && !trustTaken) {
        trustTaken = true
        return fresh { setUp.trust() }
      }
      // the demo's capture of step 2 (demo-circles-open-turnOnSaving): the tick and Continue, as he would tap them
      SetUp.Step.CODE -> if (demo == "saving") {
        savedIt = true
        if (setUp.saved()) return next()
      }
      SetUp.Step.MAKING -> make()
      SetUp.Step.READY -> send()
      SetUp.Step.SENT -> UI.post(poll, 2000)
      SetUp.Step.DONE -> finish()
      else -> {}
    }
    rebuild()
  }

  /** The state as the server has it now; [done] false when it did not say. */
  private fun state(done: (Boolean) -> Unit) {
    SusCirclesStore.send(tdlib, "GET", Circles.GENESIS, null, null) { json, _ ->
      if (isDestroyed) return@send
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      if (o != null) {
        answer = o
        setUp.answered(o)
      }
      done(o != null)
    }
  }

  /** A choice made on the state as it is now: the page may have been open for long. */
  private fun fresh(choose: () -> Unit) {
    if (busy) return
    busy = true
    state { known ->
      busy = false
      if (!known) return@state needsServer()
      choose()
      next()
    }
  }

  /** While the terminal has the bundle: what became of it. */
  private fun look() = state { next() }

  /** The terminal's QR or code, checked against the state as it is now: the one on screen may be of a run that is over. */
  private fun took(text: String) {
    val c = runCatching { Enrolment.parse(text) }.getOrNull() ?: return
    if (busy) return
    busy = true
    SusCirclesStore.send(tdlib, "GET", Circles.GENESIS, null, null) { json, e ->
      if (isDestroyed) return@send
      busy = false
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send refusedWrite(e)
      answer = o
      setUp.took(c, o)
      next()
    }
  }

  private fun make() = keys({ if (SusDemo.isActive) me.jagajaga.suslik.core.circles.DemoCircles.setUpMaterial() else Enrolment.material() }) { m -> setUp.made(m, System.currentTimeMillis()) }

  private fun fromPaper(typed: String) = keys({ setUp.fromPaper(typed) }) { m ->
    if (m == null) UI.showToast(cw.get("genesis.wrongCode").orEmpty(), Toast.LENGTH_LONG) else setUp.written(m)
  }

  /** Argon2id takes a phone a second or more: off the main thread. */
  private fun <T> keys(derive: () -> T, done: (T) -> Unit) {
    if (busy) return
    busy = true
    rebuild()
    Thread {
      val m = derive()
      UI.post {
        if (isDestroyed) return@post
        busy = false
        done(m)
        next()
      }
    }.start()
  }

  /** Asks for the state first (the terminal's code may have run out, or the bundle be there already), then sends the bundle. */
  private fun send() {
    if (busy) return
    busy = true
    rebuild()
    state { known ->
      if (!known || setUp.step() != SetUp.Step.READY) {
        busy = false
        if (!known) needsServer()
        return@state if (known) next() else rebuild()
      }
      post(System.currentTimeMillis(), false)
    }
  }

  /** The bundle made at [ts]; a 422 `clock` (this phone's is off) makes it once more at the server's time. */
  private fun post(ts: Long, clockTried: Boolean) {
    val pub = SusCirclesStore.joiningKey(context())
    val agree = pub?.let { SusApproverKey.agreePub(context()) }
    val body = agree?.let { setUp.post(pub, it, ts, clockTried) }
    if (body == null) {
      busy = false
      UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
      return rebuild()
    }
    SusCirclesStore.send(tdlib, "POST", Circles.GENESIS, body, java.util.UUID.randomUUID().toString()) { json, e ->
      if (isDestroyed) return@send
      json?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { o ->
        busy = false
        answer = o
        setUp.answered(o)
        return@send next()
      }
      if (!clockTried && e?.code == "clock" && e.serverTime > 0) return@send post(e.serverTime, true)
      // the answer may be lost and the bundle there all the same: the state says
      state { known ->
        busy = false
        if (setUp.step() != SetUp.Step.READY) return@state next()
        if (known && e != null && !Circles.unreachable(e.status, e.message)) UI.showToast(Circles.refusalWords(e) ?: PlainReason.of(e.status, e.message), Toast.LENGTH_LONG)
        else needsServer()
        rebuild()
      }
    }
  }

  /** The server's genesis is the one this device sent: pinned, and nothing of the set-up stays. */
  private fun finish() {
    val fp = setUp.fingerprint() ?: return
    if (busy) return
    busy = true
    SusCirclesStore.pin(context(), fp)
    setUp.finished()
    SusCirclesStore.refresh(context(), tdlib) {
      // the page he is on goes on from here; one he left (another page over it) moves nothing under him
      if (isDestroyed || navigationController()?.currentStackItem !== this) return@refresh
      if (SusCirclesStore.keyMissing(context())) w("audit_key.missing")?.let { UI.showToast(it, Toast.LENGTH_LONG) }
      // no answer is drafted before these two are signed: the set-up's last step, which takes this page's place
      if (SusOwnerHomeController.needed(context())) navigateTo(SusOwnerHomeController(context(), tdlib, SusOwnerHomeController.Ask.BOTH, setUp = oneTap))
      else navigateBack()
    }
  }

  // ---------------------------------------------------------------- another device, and recovery

  /**
   * This device as a new approver (PROTOCOL.md §14): its approver key and agreement key posted as a pending entry
   * under the mac of the secret it shows; the enrolled device types or scans that code, signs approver.add and posts
   * the pins back under the same secret, which this device checks before it pins anything.
   */
  private fun newDevice() {
    val pub = SusCirclesStore.joiningKey(context()) ?: return UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    // without its agreement key this phone could never be given an audit key: it is not offered to the other device, and says so
    val agree = SusApproverKey.agreePub(context()) ?: return UI.showToast(w("cannotConfirm") ?: cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    val secret = Proto.random(16)
    val body = JSONObject().put("pub", pub).put("agree_pub", agree).put("mac", Enrolment.pendingMac(secret, pub, agree)).toString()
    SusCirclesStore.send(tdlib, "POST", Circles.APPROVERS + "/pending", body, java.util.UUID.randomUUID().toString()) { json, e ->
      if (json == null) return@send refusedWrite(e)
      deviceSecret = secret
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
   * audit key the code opens (the blob's, and those wrapped to it since) wrapped to this device's own key. When the
   * chain has this device already (core [Enrolment.joining]), nothing is signed: the code has proved the genesis, and it is pinned.
   */
  private fun recover(typed: String) {
    val codeBytes = runCatching { Proto.untypedCode(typed) }.getOrNull() ?: return
    val pub = SusCirclesStore.joiningKey(context()) ?: return UI.showToast(cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    val agree = SusApproverKey.agreePub(context()) ?: return UI.showToast(w("cannotConfirm") ?: cw.get("banner.not_approver").orEmpty(), Toast.LENGTH_LONG)
    if (busy) return
    busy = true
    recovering = true
    rebuild()
    val stopped = { say: () -> Unit ->
      busy = false
      recovering = false
      rebuild()
      say()
    }
    val mismatch = { stopped { UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG) } }
    SusCirclesStore.send(tdlib, "GET", Circles.LOGS, null, null) { logsJson, e1 ->
      if (isDestroyed) return@send
      val logs = logsJson?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send stopped { refusedWrite(e1) }
      SusCirclesStore.send(tdlib, "GET", Circles.RECOVERY, null, null) { blobJson, e2 ->
        if (isDestroyed) return@send
        val blob = blobJson?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send stopped { refusedWrite(e2) }
        Thread {
          val result = runCatching {
            val g = Proto.unb64u(logs.getString("genesis"))
            val log = CircleLog(Proto.fingerprint(g))
            log.merge(logs)
            val join = Enrolment.joining(codeBytes, blob, log, pub, agree, System.currentTimeMillis())
            val recId = Proto.keyId(Proto.pubOfScalar(join.approver))
            // signed now, and again at the server's time for its one clock retry (SusCirclesStore.sendAtOnce); this log
            // is the one fetched here, so a 409 heads is shown, never signed again against it
            var ctr = log.maxCounter(recId)                // a new counter for each signature, the retry's too
            val signAt = join.add?.let { add -> { ts: Long ->
              val prepared = Circles.prepare(log, "approver.add", recId, ++ctr, listOf(add.leaf), ts)
              Circles.body(prepared.signed(Proto.unb64u(Proto.signRaw(Proto.privFromScalar(join.approver), prepared.message))), add.beside)
            } }
            Triple(log.pinned, join.seeds, signAt)
          }
          UI.post {
            if (isDestroyed) return@post
            val (fp, seeds, signAt) = result.getOrNull() ?: return@post mismatch()
            val joined = {
              SusCirclesStore.pin(context(), fp)
              SusApproverKey.keepAuditSeeds(context(), seeds)
              SusCirclesStore.refresh(context(), tdlib) { navigateBack() }
            }
            if (signAt == null) return@post joined()
            val body = runCatching { signAt(System.currentTimeMillis()) }.getOrNull() ?: return@post mismatch()
            SusCirclesStore.sendAtOnce(tdlib, "POST", Circles.APPROVERS, body, signAt, null, { null }) { ok, e ->
              if (ok != null) joined() else if (!isDestroyed) stopped { refusedWrite(e) }
            }
          }
        }.start()
      }
    }
  }

  override fun load() {
    if (deviceSecret != null) return
    if (oneTap && account == null) api("GET", "/api/v1/me") { me ->
      account = me.optString("account").takeIf { it.isNotEmpty() }
      rebuild()
    }
    api("GET", Circles.GENESIS, cache = false) { o ->
      answer = o
      // an answer under way says where it is itself
      if (!busy) {
        setUp.answered(o)
        // coming back to the page sends nothing by itself
        if (setUp.step() != SetUp.Step.READY) next()
      }
      retitle()
      rebuild()
    }
  }

  override fun destroy() {
    super.destroy()
    UI.removePendingRunnable(poll)
    UI.removePendingRunnable(pinsPoll)
    setUp.close()
    deviceSecret = null
  }

  companion object {
    private const val KEPT = "begun"

    /** Apart from the other circles preferences: nothing here opens or signs anything ([SetUp]). */
    private fun kept(c: Context) = c.getSharedPreferences(if (SusDemo.isActive) "suslik_circles_setup_demo" else "suslik_circles_setup", Context.MODE_PRIVATE)

    /** He left circles on this server: a set-up begun here is over. */
    fun forgetSetUp(c: Context) {
      kept(c).edit().clear().apply()
    }
  }
}
