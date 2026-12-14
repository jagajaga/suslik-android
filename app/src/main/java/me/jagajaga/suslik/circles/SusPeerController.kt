/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.core.circles.Peers
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Settings ▸ Connected Susliks ▸ a Suslik (docs/CIRCLES.md §10.4, §15.1): whose it is (from the verified askers
 * chain), its address and key, and the safety number, worked out here from both roots after checking that each hashes
 * to its fingerprint and that ours is the root.pin this phone verified ([Peers.checkSafety]); the server's `groups` are
 * never shown. Then the safety code to show and to scan, "Matches" (peer.verify), "Ask their Suslik" and Remove, with
 * an optional block (peer.remove and asker.revoke in one envelope).
 */
// feature: peers.verify, peers.remove, peers.ask
class SusPeerController(context: Context, tdlib: Tdlib, private val fp: String) : SusPeersBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikPeer
  override fun getName(): CharSequence = peerName(fp)

  private var safety: Peers.Safety? = null
  private var showQr = false
  /** What the last scan of their safety code said. */
  private var scanned: Peers.QrMatch? = null

  private fun me(): JSONObject? {
    val a = answer?.optJSONArray("peers") ?: return null
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("fp") == fp }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    banners()
    val p = me() ?: return@buildList
    val bound = Peers.binding(log(), fp)
    val sn = safety
    val key = s(SusStrings.PEER_KEY, Peers.shortFp(fp))
    // the address under the name (an unnamed one has it as its name); the key sits by the safety number when there is one
    val about = listOfNotNull(peerHost(fp)?.takeIf { bound != null }, key.takeIf { sn == null || !sn.ok() },
      p.optLong("paired_at").takeIf { it > 0 }?.let { s(SusStrings.PEER_PAIRED_ON, When.day(it)) }).joinToString("\n")
    val verified = p.optBoolean("verified")
    addCard(listOf(
      row(R.id.btn_suslikPeerAbout, R.drawable.baseline_group_24, peerName(fp), about, if (verified) SusMemoryRows.GREEN else SusMemoryRows.AMBER),
      row(R.id.btn_suslikPeerWhose, R.drawable.baseline_person_24, s(SusStrings.PEER_WHOSE),
        bound?.let { personName(it.person) } ?: s(SusStrings.PEER_CHOOSE_WHOSE), SusMemoryRows.PURPLE, bound?.person),
    ))
    // the safety number (§10.4), worked out here
    addHeader(s(SusStrings.SAFETY_TITLE))
    if (sn != null && !sn.ok()) {
      text(s(when (sn.failure) {
        Peers.SafetyFailure.NOT_PINNED -> SusStrings.SAFETY_NOT_PINNED
        Peers.SafetyFailure.VERSION -> SusStrings.SAFETY_UPDATE
        else -> SusStrings.SAFETY_ROOT_MISMATCH
      }), true)
    } else if (sn != null) {
      val rows = ArrayList<ListItem>()
      rows += row(R.id.btn_suslikPeerSafety, R.drawable.baseline_security_24, sn.lines().joinToString("\n"),
        s(if (verified) SusStrings.PEERS_VERIFIED else SusStrings.PEERS_UNVERIFIED) + "\n" + key, if (verified) SusMemoryRows.GREEN else SusMemoryRows.AMBER)
      if (showQr) rows += qrRow(R.id.btn_suslikPeerQr, sn.qr())
      else rows += button(R.id.btn_suslikPeerShowQr, R.drawable.baseline_visibility_24, s(SusStrings.SAFETY_SHOW_QR))
      rows += button(R.id.btn_suslikPeerScan, R.drawable.xt3000_baseline_qrcode_scan_24, s(SusStrings.SAFETY_SCAN))
      scanned?.let { m ->
        rows += row(R.id.btn_suslikPeerScanned, if (m == Peers.QrMatch.MATCH) R.drawable.baseline_check_circle_24 else R.drawable.baseline_error_24,
          s(when (m) {
            Peers.QrMatch.MATCH -> SusStrings.SAFETY_SCANNED_MATCH
            Peers.QrMatch.OTHER_PAIR -> SusStrings.SAFETY_SCANNED_OTHER
            Peers.QrMatch.NOT_SAFETY -> SusStrings.SAFETY_NOT_SAFETY
          }), null, if (m == Peers.QrMatch.MATCH) SusMemoryRows.GREEN else SusMemoryRows.RED, negative = m != Peers.QrMatch.MATCH)
      }
      if (!verified && scanned != Peers.QrMatch.OTHER_PAIR) rows += button(R.id.btn_suslikPeerMatches, R.drawable.baseline_check_24, s(SusStrings.SAFETY_MATCHES), SusMemoryRows.GREEN)
      addCard(rows)
      text(if (verified) s(SusStrings.SAFETY_VERIFIED)
        else s(SusStrings.SAFETY_HINT, bound?.let { personName(it.person) } ?: peerName(fp)) + " " + s(SusStrings.SAFETY_UNVERIFIED_ASKS))
    }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      bound?.let { button(R.id.btn_suslikPeerAsk, R.drawable.baseline_forum_24, s(SusStrings.PEER_ASK)) },
      button(R.id.btn_suslikPeerRemove, R.drawable.baseline_delete_24, s(SusStrings.PEER_REMOVE), SusMemoryRows.RED),
    ))
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikPeerWhose -> {
        val person = Peers.binding(log(), fp)?.person
        if (person != null) navigateTo(SusAskerController(context(), tdlib, person)) else bind()
      }
      R.id.btn_suslikPeerShowQr -> { showQr = true; rebuild() }
      R.id.btn_suslikPeerScan -> SusQr.scan(this, v) { text ->
        val sn = safety ?: return@scan
        scanned = Peers.compareQr(text, sn.selfFp, sn.peerFp)
        rebuild()
      }
      R.id.btn_suslikPeerMatches -> matches()
      R.id.btn_suslikPeerAsk -> navigateTo(SusPeerAskController(context(), tdlib, fp))
      R.id.btn_suslikPeerRemove -> remove()
    }
  }

  /** "Matches": peer.verify over the two fingerprints this phone checked, version 1. */
  private fun matches() {
    val l = log() ?: return
    val sn = safety?.takeIf { it.ok() } ?: return
    write(s(SusStrings.SAFETY_MATCHES), "peer.verify", listOf(Peers.verifyLeaf(l, sn)), "POST", Peers.verify(fp), fp) { load() }
  }

  private fun bind() {
    pickPerson { person, named ->
      val l = log() ?: return@pickPerson
      val leaves = ArrayList<Map<String, Any?>>(listOf(Peers.askerPeer(l, Peers.newAsker(), person, fp)))
      named?.let { leaves += it.leaf }
      write(s(SusStrings.PEER_WHOSE), "asker.peer", leaves, "POST", Peers.bind(fp), fp, content(named)) { load() }
    }
  }

  /** Remove, or remove and block: peer.remove {peer, block} with asker.revoke of its binding; a 202 says "later". */
  private fun remove() {
    val name = peerName(fp)
    choose(listOf(s(SusStrings.PEER_REMOVE), s(SusStrings.PEER_REMOVE_BLOCK))) { i ->
      val block = i == 1
      confirm(s(SusStrings.PEER_REMOVE_CONFIRM, name), s(if (block) SusStrings.PEER_REMOVE_BLOCK else SusStrings.PEER_REMOVE), R.drawable.baseline_delete_24) {
        val l = log() ?: return@confirm
        write(s(SusStrings.PEER_REMOVE), "peer.remove", Peers.remove(l, fp, block), "DELETE", Peers.peer(fp), fp) { json ->
          if (json?.let { runCatching { JSONObject(it).has("federation") }.getOrNull() } == true) UI.showToast(s(SusStrings.PEER_REMOVED_LATER), Toast.LENGTH_LONG)
          if (!isDestroyed) navigateBack()
        }
      }
    }
  }

  override fun load() {
    loadWithLog(Peers.PEERS) {}
    api("GET", Peers.safety(fp)) { o ->
      safety = Peers.checkSafety(o.asMap(), Peers.selfFp(log()), fp)
      rebuild()
    }
  }
}

/**
 * "Ask their Suslik" (§9.2, §15.1; also on the person page): the question he writes, "only them, no AI" (owner_only),
 * signed as peer.ask over exactly {text, owner_only, lang} and sent with it. It leaves at the next delivery slot; Asks ▸
 * Asked by me shows it from then on. Needs the server.
 */
// feature: peers.ask
class SusPeerAskController(context: Context, tdlib: Tdlib, private val fp: String) : SusPeersBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikPeerAsk
  override fun getName(): CharSequence = s(SusStrings.PEER_ASK)

  private var question = ""
  private var ownerOnly = false

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    banners()
    val bound = Peers.binding(log(), fp)
    if (bound == null) {
      text(s(SusStrings.PEER_ASK_UNBOUND), true)
      return@buildList
    }
    // the peer's tile as on Connected Susliks: green once verified
    val a = answer?.optJSONArray("peers")
    val verified = a != null && (0 until a.length()).any { a.optJSONObject(it)?.let { p -> p.optString("fp") == fp && p.optBoolean("verified") } == true }
    addCard(listOf(row(R.id.btn_suslikPeerAskTo, R.drawable.baseline_group_24, peerName(fp), peerHost(fp) ?: s(SusStrings.PEER_KEY, Peers.shortFp(fp)),
      if (verified) SusMemoryRows.GREEN else SusMemoryRows.AMBER)))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(
      row(R.id.btn_suslikPeerAskText, R.drawable.baseline_edit_24, question.ifEmpty { s(SusStrings.PEER_ASK_TEXT) },
        if (question.isEmpty()) s(SusStrings.PEER_ASK_TEXT_HINT) else null, SusMemoryRows.BLUE),
      toggle(R.id.btn_suslikPeerAskOwnerOnly, R.drawable.baseline_lock_24, s(SusStrings.PEER_ASK_OWNER_ONLY), Toggle(ownerOnly, SusMemoryRows.GREY)),
    ))
    if (Peers.askable(question)) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikPeerAskSend, R.drawable.baseline_send_24, s(SusStrings.PEER_ASK_SEND), SusMemoryRows.GREEN)))
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikPeerAskText -> ask(s(SusStrings.PEER_ASK_TEXT), question) { typed ->
        if (!Peers.askable(typed)) return@ask false
        question = typed
        rebuild()
        true
      }
      R.id.btn_suslikPeerAskOwnerOnly -> { ownerOnly = !ownerOnly; rebuild() }
      R.id.btn_suslikPeerAskSend -> send()
    }
  }

  private fun send() {
    val l = log() ?: return
    val a = Peers.ask(l, fp, question, ownerOnly, java.util.Locale.getDefault().language.takeIf { it.isNotEmpty() })
    write(s(SusStrings.PEER_ASK_SEND), "peer.ask", listOf(a.leaf), "POST", Peers.asks(fp), fp, a.extra()) { json ->
      val sendAt = json?.let { runCatching { JSONObject(it).optLong("send_at") }.getOrNull() }?.takeIf { it > 0 }
      sendAt?.let { UI.showToast(s(SusStrings.PEER_ASK_SENT, When.`when`(it)), Toast.LENGTH_LONG) }
      if (!isDestroyed) {
        question = ""
        navigateTo(SusAskedByMeController(context(), tdlib))
      }
    }
  }

  override fun load() {
    loadWithLog(Peers.PEERS) { }
    rebuild()
  }
}

/**
 * Asks ▸ Asked by me (§9.2, §15.1): the owner's questions to other Susliks, newest first, with their state (leaves at,
 * waiting, answered, closed) and the answer. An answer is another Suslik's words: shown in the fixed "someone else's
 * words" component, never acted on. The phone's copy first (cache.offline).
 */
// feature: asks.outgoing
class SusAskedByMeController(context: Context, tdlib: Tdlib) : SusPeersBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAskedByMe
  override fun getName(): CharSequence = s(SusStrings.ASKED_BY_ME)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val asks = a.optJSONArray("asks")
    val list = if (asks == null) emptyList() else (0 until asks.length()).mapNotNull { asks.optJSONObject(it) }
    if (list.isEmpty()) text(s(SusStrings.ASKED_EMPTY))
    for (o in list) {
      val peer = o.optString("peer").takeIf { Peers.isFp(it) }
      val state = o.optString("state")
      val line = when (state) {
        "queued" -> s(SusStrings.ASKED_QUEUED, When.`when`(o.optLong("send_at")))
        "waiting" -> s(SusStrings.ASKED_WAITING, When.`when`(o.optLong("sent_at") / 1000))
        "answered" -> s(SusStrings.ASKED_ANSWERED, When.`when`(o.optLong("answered_at") / 1000))
        else -> s(SusStrings.ASKED_CLOSED)
      }
      val tile = when (state) {
        "answered" -> SusMemoryRows.GREEN
        "closed" -> SusMemoryRows.GREY
        else -> SusMemoryRows.BLUE
      }
      val rows = ArrayList<ListItem>()
      rows += row(R.id.btn_suslikAskedPeer, R.drawable.baseline_group_24, peerName(peer), line, tile, peer)
      rows += row(R.id.btn_suslikAskedText, R.drawable.baseline_forum_24, me.jagajaga.suslik.core.circles.AskText.foreign(o.optString("text")), null, SusMemoryRows.BLUE)
      o.optString("answer").takeIf { o.opt("answer") is String && it.isNotEmpty() }?.let {
        // another Suslik's words: the fixed component's look (quote tile, control characters stripped, lines capped)
        rows += row(R.id.btn_suslikAskedAnswer, R.drawable.baseline_format_quote_close_24, me.jagajaga.suslik.core.circles.AskText.foreign(it), s(SusStrings.ASKED_ANSWER), SusMemoryRows.GREY)
      }
      addCard(rows)
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    }
  }

  override fun onClick(v: View) {
    if (v.id == R.id.btn_suslikAskedPeer) ((v.tag as? ListItem)?.let { payload(it) } as? String)?.let { navigateTo(SusPeerController(context(), tdlib, it)) }
  }

  override fun load() = loadWithLog(Peers.OUTGOING) {}
}
