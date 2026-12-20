/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.ConfirmNumber
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusTextBlock
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

/**
 * "Confirm it's {person}" (design 13): a phone that opened {person}'s invite is confirmed by number matching, with
 * nothing typed ([ConfirmNumber]). Opened with [sendFirst] (his tap on "Confirm it's {person}" on the Questions tab),
 * it sends that phone a number at once: one fingerprint (asker.nonce, with asker.pending when the log has not recorded
 * the phone yet). Then, as numbered steps: the number is on that phone's screen; call {person} and ask which one they
 * see; tap the same one here, among three. The right one signs asker.confirm (the second fingerprint) and what the
 * phone asked reaches him. A wrong one signs nothing and is offered no more ([SusCirclesStore.missedOne]): "Send a new
 * number" or "Remove this phone". "{person} sees none of these" removes the phone. The three are offered only on the
 * device whose key signed that number ([ConfirmNumber.Step.ELSEWHERE]); on any other he sends a new one first, so a
 * wrong tap kept on one device never leaves a one-in-two guess on another.
 *
 * Who the phone is for comes from the verified log, and its key from the server only once it hashes to the key the
 * log (or the to-do) names and no other asker in the log has it ([ConfirmNumber.phone]); else a plain line says why
 * and nothing is signed. The three numbers come from the signed nonce alone, so the screen shows the same three in the
 * same places each time it opens.
 */
// feature: askers.confirm, askers.revoke
class SusConfirmPhoneController(
  context: Context, tdlib: Tdlib, private val asker: String, private val credSha: String, private val credPub: String? = null,
  private val sendFirst: Boolean = false,
) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConfirmPhone

  // whose invite it is comes from the log, also when the phone does not check out (the screen then says why). "Confirm
  // it's {person}" only while there is that to do: a phone removed, or one whose key can't be confirmed here (another
  // invite's, or not the one named), is under their name alone
  override fun getName(): CharSequence {
    val log = SusCirclesStore.log(context())
    val p = phone()
    val person = p?.person ?: log?.askers()?.get(asker)?.person ?: return ""
    val confirmable = p != null && log != null && stepOf(log, p) != ConfirmNumber.Step.REMOVED
    return (if (confirmable) said("confirm.button", "person" to firstName(personName(person))) else personName(person)).orEmpty()
  }

  /** The server's to-do for this phone (GET /v1/asks `to_confirm`): when it opened the invite, and what it asked that waits. */
  private var todo: JSONObject? = null

  /** This phone on the askers answer (GET /v1/askers `devices`): its key, and when it registered. */
  private var device: JSONObject? = null

  /** A signature on its way: nothing else is offered until it is done. */
  private var busy = false

  /** The first number is sent by itself only once: his tap on "Confirm it's {person}" was for it. */
  private var sentFirst = !sendFirst

  /** The log was brought up to date since the screen opened: only then can it say no number was sent yet. */
  private var logFresh = false

  /** The number (its nonce) whose three he tapped one of: the three go at once, so a second tap queued before the redraw does nothing. */
  private var tappedFor: String? = null

  /** Where confirming stands, by the verified log, this device's wrong taps and its own key. */
  private fun stepOf(log: me.jagajaga.suslik.core.circles.CircleLog, p: ConfirmNumber.Phone): ConfirmNumber.Step =
    ConfirmNumber.step(log, p, SusCirclesStore.missed(context()), SusApproverKey.keyId())

  private fun keyOf(o: JSONObject?): String? = o?.opt("cred_pub") as? String

  private fun phone(): ConfirmNumber.Phone? = ConfirmNumber.phone(SusCirclesStore.log(context()), asker, credSha, credPub ?: keyOf(device) ?: keyOf(todo))

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    banners()
    val log = SusCirclesStore.log(context()) ?: return@buildList
    val p = phone()
    if (p == null) {
      if (answer == null) return@buildList
      val pe = log.askers()[asker]?.person ?: return@buildList
      // the log names that key under someone else: nothing is signed for it here, not even its removal (desk-core
      // would cut that key off for every asker that names it)
      if (ConfirmNumber.taken(log, asker, credSha)) {
        text(said("confirm.taken", "person" to firstName(personName(pe))), true)
        return@buildList
      }
      // its key does not hash to the one named: it can't be confirmed; removing it and a new invite can be done here
      text(said("confirm.unknown", "person" to firstName(personName(pe))), true)
      if (mayApprove() && !busy && ConfirmNumber.logState(log, asker, credSha) != "revoked") removeCard(null)
      if (mayApprove() && !busy) w("asker.reinvite")?.let {
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        addCard(listOf(row(R.id.btn_suslikConfirmReinvite, R.drawable.baseline_person_add_24, it, null, SusMemoryRows.GREEN, pe)))
      }
      return@buildList
    }
    val person = personName(p.person)
    val first = firstName(person)
    val step = stepOf(log, p)
    // who: their row (it opens their page), when that phone opened the invite, and what it asked that waits
    val opened = ((todo?.opt("opened_at") ?: device?.opt("registered_at")) as? Number)?.toLong()
    val head = listOfNotNull(person, circleName(log.circleOf(p.person))).joinToString(" · ")
    val sub = listOfNotNull(said("confirm.title"), opened?.let { ago(it) }).joinToString(" · ").ifEmpty { null }
    val waits = todo?.takeIf { it.optInt("held") > 0 && step != ConfirmNumber.Step.CONFIRMED }?.let { line(it, "line", "person" to first) }
    addCard(listOfNotNull(
      row(R.id.btn_suslikConfirmPerson, R.drawable.baseline_person_24, head, sub, when (step) {
        ConfirmNumber.Step.CONFIRMED -> SusMemoryRows.GREEN
        ConfirmNumber.Step.REMOVED -> SusMemoryRows.GREY
        else -> SusMemoryRows.AMBER
      }, p.person),
      waits?.let { textBlock(R.id.btn_suslikConfirmText, null, it) },
    ))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    // a removed phone has nothing left to do: its own line, no steps
    if (step == ConfirmNumber.Step.REMOVED) {
      // its tap opens their page, where the new invite its note speaks of is made
      said("confirm.removed")?.let { addCard(listOf(row(R.id.btn_suslikConfirmPerson, R.drawable.baseline_close_24, it, said("confirm.removed.note", "person" to first), SusMemoryRows.GREY, p.person))) }
      return@buildList
    }
    addCard(steps(log, p, step, first))
    // the phone is not theirs: removed, and nothing it asked reaches him; one red row wherever it is offered
    if (mayApprove() && !busy && step != ConfirmNumber.Step.CONFIRMED) removeCard(if (step == ConfirmNumber.Step.CHOOSE) said("confirm.none", "person" to first) else null)
    if (step == ConfirmNumber.Step.CHOOSE) text(said("confirm.foot", "person" to first))
  }

  /** Removing the phone: one red row ([title], "Remove this phone" by default) over what it does, the same at every step. */
  private fun MutableList<ListItem>.removeCard(title: String?) {
    (title ?: said("confirm.remove"))?.let {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(row(R.id.btn_suslikConfirmNone, R.drawable.baseline_close_24, it, said("confirm.removes"), SusMemoryRows.RED, credSha)))
    }
  }

  /**
   * The three steps (design 13), each a numbered text block: the number on that phone (sent, or to send), asking them
   * which one they see, and tapping it among [ConfirmNumber.choices] (or, after a wrong tap, a new number or removing
   * the phone; once confirmed, that it is).
   */
  private fun steps(log: me.jagajaga.suslik.core.circles.CircleLog, p: ConfirmNumber.Phone, step: ConfirmNumber.Step, first: String): List<ListItem> {
    val rows = ArrayList<ListItem>()
    val done = SusTextBlock.Step.DONE
    val nonce = ConfirmNumber.nonce(log, p)
    val act = mayApprove() && !busy
    // 1: the number on that phone; from the second one on, its open page may still show the one before; once confirmed,
    // that a number was sent, not that one is on its screen now
    if (step == ConfirmNumber.Step.SEND) {
      said("confirm.send")?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, said("confirm.send.note", "person" to first), step = if (busy) SusTextBlock.Step.BUSY else SusTextBlock.Step.NOW, number = 1) }
      if (act) said("confirm.sendIt")?.let { rows += chipsRow(R.id.btn_suslikConfirmChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_send_24, it, primary = true) to { send(p) }))) }
    } else if (step == ConfirmNumber.Step.CONFIRMED) {
      said("confirm.sent.done")?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, step = done, number = 1) }
    } else if (ConfirmNumber.sent(log, p) > 1) {
      // the asker page shows a new number by itself (suslik#297): nothing to ask them to reload
      said("confirm.sentAgain")?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, step = done, number = 1) }
    } else said("confirm.sent")?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, step = done, number = 1) }
    // 2: ask them, by a call or face to face
    val asking = when (step) {
      ConfirmNumber.Step.CHOOSE -> SusTextBlock.Step.NOW
      ConfirmNumber.Step.SEND, ConfirmNumber.Step.ELSEWHERE -> SusTextBlock.Step.LATER
      else -> done
    }
    said("confirm.call", "person" to first)?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, said("confirm.call.note").takeIf { asking != done }, step = asking, number = 2) }
    // 3: the same number, tapped here
    when (step) {
      ConfirmNumber.Step.CHOOSE -> {
        said("confirm.tap")?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, step = if (busy || tappedFor != null) SusTextBlock.Step.BUSY else SusTextBlock.Step.NOW, number = 3) }
        // gone at his first tap: a second one queued before the redraw finds nothing to tap ([tapped])
        if (act && nonce != null && tappedFor == null) rows += chipsRow(R.id.btn_suslikConfirmNumbers, Chips(ConfirmNumber.choices(p.credPub, p.asker, nonce).map { n ->
          SusChipsView.Chip(0, ConfirmNumber.shown(n)) to { tapped(p, nonce, n) }
        }, columns = ConfirmNumber.CHOICES))
      }
      // a wrong tap, or a number another device sent: a new number here; removing it is the red row under the steps
      ConfirmNumber.Step.MISSED, ConfirmNumber.Step.ELSEWHERE -> {
        val missed = step == ConfirmNumber.Step.MISSED
        // the ring stands by the text's first line: what went wrong is that line, what to do the note under it
        said(if (missed) "confirm.missed" else "confirm.elsewhere")?.let {
          rows += textBlock(R.id.btn_suslikConfirmStep, null, it, said(if (missed) "confirm.missed.note" else "confirm.elsewhere.note"),
            step = if (busy) SusTextBlock.Step.BUSY else SusTextBlock.Step.NOW, number = 3)
        }
        if (act) said("confirm.again")?.let { rows += chipsRow(R.id.btn_suslikConfirmChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_autorenew_24, it, primary = true) to { send(p) }))) }
      }
      ConfirmNumber.Step.CONFIRMED -> said("confirm.done", "person" to first)?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, said("confirm.done.note"), step = done, number = 3) }
      else -> said("confirm.tap")?.let { rows += textBlock(R.id.btn_suslikConfirmStep, null, it, step = SusTextBlock.Step.LATER, number = 3) }
    }
    return rows
  }

  /**
   * A number tapped: the right one signs asker.confirm; a wrong one signs nothing, and these three are offered no more.
   * Only the first tap on these three counts, and only while they are this device's to offer ([ConfirmNumber.step]).
   */
  private fun tapped(p: ConfirmNumber.Phone, nonce: String, digits: String) {
    if (busy || !mayApprove() || tappedFor == nonce) return
    val log = SusCirclesStore.log(context()) ?: return
    if (stepOf(log, p) != ConfirmNumber.Step.CHOOSE || ConfirmNumber.nonce(log, p) != nonce) return
    tappedFor = nonce
    if (!ConfirmNumber.right(p.credPub, p.asker, nonce, digits)) {
      SusCirclesStore.missedOne(context(), nonce)
      rebuild()
      return
    }
    // the right one: if he does not give the fingerprint, the three are back for him to tap again
    sign(said("confirm.button", "person" to firstName(personName(p.person))).orEmpty(), Save.confirmDevice(log, p.asker, p.credSha), needsServer = true,
      stopped = { tappedFor = null })
  }

  /** A number for that phone (the first, or a new one): asker.nonce, with asker.pending the first time; needs the server, so "it is on that phone" is true. */
  private fun send(p: ConfirmNumber.Phone) {
    if (busy || !mayApprove()) return
    val log = SusCirclesStore.log(context()) ?: return
    sign(said(if (ConfirmNumber.sent(log, p) > 0) "confirm.again" else "confirm.sendIt").orEmpty(), Save.sendCode(log, p.asker, p.credSha, System.currentTimeMillis()), needsServer = true)
  }

  /**
   * The phone is not theirs: that device revoked (asker.revoke); nothing it asked reaches him. Never a key the log names
   * under another asker ([ConfirmNumber.taken]): desk-core would cut it off for that asker too.
   */
  private fun remove() {
    if (busy || !mayApprove()) return
    val log = SusCirclesStore.log(context()) ?: return
    if (ConfirmNumber.taken(log, asker, credSha)) return
    sign(said("confirm.remove").orEmpty(), Save.removeDevice(log, asker, credSha), needsServer = false) { navigateBack() }
  }

  /** One of this screen's signatures: the screen waits while it is on its way, and shows the log as it is once it is done. */
  private fun sign(title: String, s: Save, needsServer: Boolean, stopped: (() -> Unit)? = null, after: (() -> Unit)? = null) {
    busy = true
    rebuild()
    val idle = { busy = false; stopped?.invoke(); if (!isDestroyed) rebuild() }
    signed(title, s.method, s.path, s.about, needsServer = needsServer, stopped = idle, done = {
      SusCirclesStore.refresh(context(), tdlib) {
        if (isDestroyed) return@refresh
        busy = false
        after?.invoke() ?: load()
      }
    }) { it.change(s.leaves.first()["op"] as String, s.leaves, s.extra(), null) }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    when (v.id) {
      // their page: back to it when it opened this screen
      R.id.btn_suslikConfirmPerson -> (payload(item) as? String)?.let { pe ->
        if (previousStackItem() is SusAskerController) navigateBack() else navigateTo(SusAskerController(context(), tdlib, pe))
      }
      R.id.btn_suslikConfirmNone -> remove()
      // a phone whose key can't be checked: a new invite, made on their page (its link and QR are there)
      R.id.btn_suslikConfirmReinvite -> (payload(item) as? String)?.let { pe -> navigateTo(SusAskerController(context(), tdlib, pe, reinvite = true)) }
    }
  }

  /** The first number, once, when he opened this screen to send it and none is on that phone yet. */
  private fun sendFirstNumber() {
    if (sentFirst || !logFresh || !ready || isDestroyed || busy || !mayApprove()) return
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return
    val p = phone() ?: return
    if (stepOf(log, p) != ConfirmNumber.Step.SEND) {
      sentFirst = true
      return
    }
    sentFirst = true
    send(p)
  }

  override fun logCame() {
    logFresh = true
    super.logCame()
    sendFirstNumber()
  }

  override fun load() {
    loadWithLog(Circles.ASKERS) { o ->
      SusCirclesStore.keepAskers(context(), o)
      val people = o.optJSONArray("people")
      device = (0 until (people?.length() ?: 0)).mapNotNull { people?.optJSONObject(it)?.optJSONArray("devices") }
        .flatMap { d -> (0 until d.length()).mapNotNull { d.optJSONObject(it) } }
        .firstOrNull { it.optString("asker") == asker && it.optString("cred_sha256") == credSha }
      sendFirstNumber()
    }
    api("GET", Circles.ASKS + "?state=open") { o ->
      val list = o.optJSONArray("to_confirm")
      todo = (0 until (list?.length() ?: 0)).mapNotNull { list?.optJSONObject(it) }.firstOrNull { it.optString("asker") == asker && it.optString("cred_sha256") == credSha }
      rebuild()
    }
  }

  /**
   * The demo captures demo-circles-open-confirmWrong and confirmRightSheet: a wrong number tapped, or the right one (its
   * signing sheet open); false until the three are on screen.
   */
  fun demoTap(right: Boolean): Boolean {
    val log = SusCirclesStore.log(context()) ?: return false
    val p = phone() ?: return false
    if (busy || stepOf(log, p) != ConfirmNumber.Step.CHOOSE) return false
    val nonce = ConfirmNumber.nonce(log, p) ?: return false
    val n = ConfirmNumber.choices(p.credPub, p.asker, nonce).first { ConfirmNumber.right(p.credPub, p.asker, nonce, it) == right }
    tapped(p, nonce, n)
    return true
  }

  /** The demo capture demo-circles-open-confirmSendSheet: "Send the number" tapped, its signing sheet open; false until it is on screen. */
  fun demoSend(): Boolean {
    val log = SusCirclesStore.log(context()) ?: return false
    val p = phone() ?: return false
    if (busy || !ready || stepOf(log, p) != ConfirmNumber.Step.SEND) return false
    send(p)
    return true
  }
}
