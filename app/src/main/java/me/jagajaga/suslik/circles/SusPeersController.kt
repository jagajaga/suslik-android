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
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Settings ▸ Connected Susliks (docs/CIRCLES.md §10.4, §15.1). On top, federation's cards: a Suslik that paired with
 * an invite of ours ("whose is it?", bound with asker.peer), a restore that paused the connections (rejoin each with
 * peer.rejoin), a peer asking to rejoin a group this Suslik is the hub of (peer.add, after checking with its owner),
 * and the informational ones. Then "Connect a Suslik": the invite's QR and link (peer.invite), or scanning another
 * owner's code; then each peer, verified or not, with the person it belongs to. The list is the phone's copy first
 * (cache.offline); every write needs the server. A peer's fingerprint, group and endpoint are only ever shown, compared
 * and signed over, never followed.
 */
// feature: peers.pair, peers.rejoin, peers.revoke
class SusPeersController(context: Context, tdlib: Tdlib) : SusPeersBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikPeers
  override fun getName(): CharSequence = s(SusStrings.PEERS_TITLE)

  private var cards: List<JSONObject> = emptyList()
  /** The invite made here: its link, shown as a QR and a line, until it expires (epoch s). */
  private var invite: Pair<String, Long>? = null
  /** A code to accept once the page and the log are ready (a suslik://peer link, or a scan). */
  var pendingCode: String? = null

  private fun peers(): List<JSONObject> {
    val a = answer?.optJSONArray("peers") ?: return emptyList()
    // federation lists a peer once per group it shares with this Suslik: one row each
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { Peers.isFp(it.optString("fp")) }.distinctBy { it.optString("fp") }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    banners()
    for (c in cards) {
      cardRows(c)?.let { addCard(it); add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL)) }
    }
    val connect = ArrayList<ListItem>()
    invite?.let { (link, expires) ->
      connect += qrRow(R.id.btn_suslikPeersQr, link)
      // the link in full is a long code: the row says what it is, its start and the server it goes through
      val shown = link.substringAfter("://").substringBefore('#') + "#" + link.substringAfter('#').take(12) + "…"
      connect += row(R.id.btn_suslikPeersLink, R.drawable.baseline_link_24, s(SusStrings.PEERS_COPY_LINK), shown, SusMemoryRows.GREEN, link)
    } ?: run { connect += button(R.id.btn_suslikPeersConnect, R.drawable.baseline_person_add_24, s(SusStrings.PEERS_CONNECT), SusMemoryRows.GREEN) }
    connect += button(R.id.btn_suslikPeersScan, R.drawable.xt3000_baseline_qrcode_scan_24, s(SusStrings.PEERS_SCAN))
    addCard(connect)
    invite?.let { (_, expires) -> text(s(SusStrings.PEERS_CONNECT_HINT, When.`when`(expires))) }
    val rows = peers().map { p ->
      val fp = p.optString("fp")
      val state = when {
        p.optBoolean("blocked") -> s(SusStrings.PEERS_BLOCKED)
        p.optString("state") == "quarantined" -> s(SusStrings.PEERS_PAUSED)
        p.optBoolean("verified") -> s(SusStrings.PEERS_VERIFIED)
        else -> s(SusStrings.PEERS_UNVERIFIED)
      }
      // the address, as the Mac shows it; an unnamed one already has it as its title
      val host = peerHost(fp)?.takeIf { Peers.binding(log(), fp) != null }
      val tile = when {
        p.optBoolean("blocked") -> SusMemoryRows.GREY
        p.optBoolean("verified") && p.optString("state") != "quarantined" -> SusMemoryRows.GREEN
        else -> SusMemoryRows.AMBER
      }
      row(R.id.btn_suslikPeersPeer, R.drawable.baseline_group_24, peerName(fp), listOfNotNull(state, host).joinToString("\n"), tile, fp)
    }
    if (answer != null) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addHeader(s(SusStrings.PEERS_LIST))
      if (rows.isEmpty()) text(s(SusStrings.PEERS_EMPTY)) else addCard(rows)
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikPeersAskedByMe, R.drawable.baseline_history_24, s(SusStrings.ASKED_BY_ME))))
      revocationRows()
    }
  }

  /** "If your server is taken over" (§10.7): keep this phone's copy of the pre-signed revocation, or send it. */
  private fun MutableList<ListItem>.revocationRows() {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addHeader(s(SusStrings.REVOKE_HEADER))
    if (SusPeersStore.revocation(context()) == null) {
      addCard(listOf(button(R.id.btn_suslikPeersRevocationKeep, R.drawable.baseline_security_24, s(SusStrings.REVOKE_KEEP))))
      text(s(SusStrings.REVOKE_KEEP_HINT))
    } else {
      addCard(listOf(button(R.id.btn_suslikPeersRevoke, R.drawable.baseline_report_24, s(SusStrings.REVOKE_ACTION), SusMemoryRows.RED)))
      val known = SusPeersStore.endpoints(context()).size
      text(s(if (one(known)) SusStrings.REVOKE_HINT_ONE else SusStrings.REVOKE_HINT, known))
    }
  }

  /** A card's rows: its line in the app's words, and what can be done about it; null for one with nothing to show. */
  private fun cardRows(c: JSONObject): List<ListItem>? {
    val kind = c.optString("kind")
    val peer = c.optString("peer").takeIf { Peers.isFp(it) }
    val chips = ArrayList<Pair<SusChipsView.Chip, () -> Unit>>()
    val (line, tile) = when (kind) {
      "paired" -> {
        if (peer != null) chips += SusChipsView.Chip(R.drawable.baseline_person_add_24, s(SusStrings.PEER_CHOOSE_WHOSE)) to { bind(peer) }
        s(SusStrings.CARD_PAIRED) to SusMemoryRows.AMBER
      }
      "rejoin" -> {
        val group = c.optString("group")
        if (peer != null && group.isNotEmpty()) chips += SusChipsView.Chip(R.drawable.baseline_group_24, s(SusStrings.CARD_REJOIN_ACCEPT)) to { acceptRejoin(c, group, peer) }
        s(SusStrings.CARD_REJOIN, peerName(peer)) to SusMemoryRows.AMBER
      }
      "restored", "quarantined" -> {
        chips += SusChipsView.Chip(R.drawable.baseline_group_24, s(SusStrings.CARD_REJOIN_DO)) to { rejoin(c) }
        (if (kind == "restored") s(SusStrings.CARD_RESTORED)
        else peer?.let { s(SusStrings.CARD_QUARANTINED_WHO, peerName(it)) } ?: s(SusStrings.CARD_QUARANTINED)) to SusMemoryRows.RED
      }
      "removed" -> s(SusStrings.CARD_REMOVED) to SusMemoryRows.GREY
      "epoch_mismatch" -> s(SusStrings.CARD_EPOCH) to SusMemoryRows.GREY
      "endpoint.moved" -> s(SusStrings.CARD_MOVED, peerName(peer)) to SusMemoryRows.BLUE
      "keypackage.request" -> s(SusStrings.CARD_KEYPACKAGE, peerName(peer)) to SusMemoryRows.GREY
      else -> s(SusStrings.CARD_OTHER) to SusMemoryRows.GREY
    }
    chips += SusChipsView.Chip(R.drawable.baseline_close_24, s(SusStrings.CARD_DISMISS)) to { dismiss(c) }
    val at = c.optLong("at").takeIf { it > 0 }?.let { When.`when`(it) }
    // a new one says which Suslik it is, its address over the time, as the Mac's card does
    val detail = if (kind == "paired") listOfNotNull(peerHost(peer), at).joinToString("\n").ifEmpty { null } else at
    return listOf(row(R.id.btn_suslikPeersCard, R.drawable.baseline_info_24, line, detail, tile, c), chipsRow(R.id.btn_suslikPeersCardChips, Chips(chips)))
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    when (v.id) {
      R.id.btn_suslikPeersConnect -> makeInvite()
      R.id.btn_suslikPeersScan -> SusQr.scan(this, v) { text -> took(text) }
      R.id.btn_suslikPeersLink -> (payload(item) as? String)?.let { UI.copyText(it, R.string.CopiedLink) }
      R.id.btn_suslikPeersPeer -> (payload(item) as? String)?.let { navigateTo(SusPeerController(context(), tdlib, it)) }
      R.id.btn_suslikPeersAskedByMe -> navigateTo(SusAskedByMeController(context(), tdlib))
      R.id.btn_suslikPeersRevocationKeep -> keepRevocation()
      R.id.btn_suslikPeersRevoke -> revoke()
    }
  }

  // ---------------------------------------------------------------- connect

  /** "Connect a Suslik": peer.invite; the answer's code is checked (its fp is this Suslik's root.pin) before it shows. */
  private fun makeInvite() {
    val l = log() ?: return
    val server = SusPeersStore.server() ?: return UI.showToast(s(SusStrings.PEERS_NEEDS_SERVER), Toast.LENGTH_LONG)
    write(s(SusStrings.PEERS_CONNECT), "peer.invite", listOf(Peers.invite(l, null)), "POST", Peers.INVITES, "invite") { json ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@write
      val code = o.optString("code")
      val ok = runCatching { Peers.checkOwnInvite(code, o.optJSONObject("payload")?.asMap(), Peers.selfFp(log())) }.isSuccess
      if (!ok) {
        UI.showToast(s(SusStrings.SAFETY_NOT_PINNED), Toast.LENGTH_LONG)
        return@write
      }
      invite = Peers.link(server, code) to o.optLong("expires")
      load()
    }
  }

  /** What the camera read: an invite (accept it), or nothing of ours. */
  private fun took(text: String) {
    val code = Peers.codeOf(text)
    if (code == null) {
      UI.showToast(s(SusStrings.INVITE_BAD), Toast.LENGTH_LONG)
      return
    }
    accept(code)
  }

  /**
   * Accepting another owner's invite (§10.4 step 2): the payload decoded here (another suite is refused: "update one of
   * the apps"), whose Suslik it is, then one envelope with peer.accept {group, fp, person} and asker.peer {person, root},
   * and person.name for someone new, posted with the code.
   */
  fun accept(code: String) {
    val inv = try {
      Peers.decode(code)
    } catch (e: Peers.InviteRefused) {
      UI.showToast(s(if (e.failure == Peers.InviteFailure.SUITE) SusStrings.INVITE_SUITE else SusStrings.INVITE_BAD), Toast.LENGTH_LONG)
      return
    }
    if (inv.fp == Peers.selfFp(log())) {
      UI.showToast(s(SusStrings.INVITE_SELF), Toast.LENGTH_LONG)
      return
    }
    if (peers().any { it.optString("fp") == inv.fp }) {
      navigateTo(SusPeerController(context(), tdlib, inv.fp))
      return
    }
    pickPerson { person, named ->
      val l = log() ?: return@pickPerson
      val leaves = ArrayList<Map<String, Any?>>(Peers.accept(l, inv, person, Peers.newAsker()))
      named?.let { leaves += it.leaf }
      val extra = HashMap<String, Any?>(mapOf("code" to inv.code))
      content(named)?.let { extra.putAll(it) }
      write(s(SusStrings.PEERS_CONNECT), "peer.accept", leaves, "POST", Peers.ACCEPT, inv.fp, extra) {
        if (!isDestroyed) navigateTo(SusPeerController(context(), tdlib, inv.fp))
      }
    }
  }

  // ---------------------------------------------------------------- cards

  /** The `paired` card: whose Suslik paired with our invite (asker.peer, and person.name for someone new). */
  private fun bind(fp: String) {
    pickPerson { person, named ->
      val l = log() ?: return@pickPerson
      val leaves = ArrayList<Map<String, Any?>>(listOf(Peers.askerPeer(l, Peers.newAsker(), person, fp)))
      named?.let { leaves += it.leaf }
      write(s(SusStrings.PEER_WHOSE), "asker.peer", leaves, "POST", Peers.bind(fp), fp, content(named)) { load() }
    }
  }

  /** Rejoin after a restore: one peer.rejoin per paused group (the card's, or every paused one for `restored`). */
  private fun rejoin(c: JSONObject) {
    val groups = c.optString("group").takeIf { it.isNotEmpty() && c.opt("group") is String }?.let { listOf(it) }
      ?: peers().filter { it.optString("state") == "quarantined" }.map { it.optString("group") }.filter { it.isNotEmpty() }.distinct()
    rejoinNext(groups)
  }

  private fun rejoinNext(groups: List<String>) {
    val g = groups.firstOrNull() ?: return load()
    val l = log() ?: return
    val leaf = runCatching { Peers.rejoin(l, g) }.getOrNull() ?: return rejoinNext(groups.drop(1))
    write(s(SusStrings.CARD_REJOIN_DO), "peer.rejoin", listOf(leaf), "POST", Peers.REJOIN, g) { rejoinNext(groups.drop(1)) }
  }

  /** The hub's side: a restored peer asks to rejoin; after checking with its owner, peer.add {group, peer}. */
  private fun acceptRejoin(c: JSONObject, group: String, peer: String) {
    confirm(s(SusStrings.CARD_REJOIN, peerName(peer)),
      s(SusStrings.CARD_REJOIN_ACCEPT), R.drawable.baseline_group_24) {
      val l = log() ?: return@confirm
      val leaf = runCatching { Peers.add(l, group, peer) }.getOrNull() ?: return@confirm
      write(s(SusStrings.CARD_REJOIN_ACCEPT), "peer.add", listOf(leaf), "POST", Peers.REJOIN_ACCEPT, peer) { load() }
    }
  }

  private fun dismiss(c: JSONObject) {
    val path = runCatching { Peers.dismiss(c.optString("id")) }.getOrNull() ?: return
    api("POST", path, "{}") { cards = cards.filter { it !== c }; rebuild() }
  }

  // ---------------------------------------------------------------- the pre-signed revocation

  /**
   * peer.revocation {agree_pub} (an approval only): the server answers with the revocation its signer made once,
   * sealed to this phone's key-agreement key. Kept only when it opens and is this Suslik's own, signed by its root.
   */
  private fun keepRevocation() {
    val l = log() ?: return
    val agree = SusApproverKey.agreePub()
    val leaf = agree?.let { runCatching { Peers.revocationLeaf(l, it) }.getOrNull() }
    if (agree == null || leaf == null) return UI.showToast(s(SusStrings.REVOKE_NO_KEY), Toast.LENGTH_LONG)
    write(s(SusStrings.REVOKE_KEEP), "peer.revocation", listOf(leaf), "POST", Peers.REVOCATION, "revocation") { json ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@write
      val notice = runCatching {
        Peers.openRevocation(SusApproverKey.agreement(), agree, o.optString("wrapped"), Peers.selfFp(log()))
      }.getOrNull()
      if (notice == null) {
        UI.showToast(s(SusStrings.REVOKE_BAD), Toast.LENGTH_LONG)
        return@write
      }
      SusPeersStore.keepRevocation(context(), notice)
      rebuild()
    }
  }

  /**
   * "This server was taken over": behind a confirmation whose Revoke works only once "Someone else has taken over my
   * server" is switched on (as on the Mac and iPhone), the kept notice goes, unchanged, to each peer's /notice.
   */
  private fun revoke() {
    val notice = SusPeersStore.revocation(context()) ?: return
    val endpoints = SusPeersStore.endpoints(context())
    if (endpoints.isEmpty()) return UI.showToast(s(SusStrings.REVOKE_NONE), Toast.LENGTH_LONG)
    confirmWithSwitch(s(SusStrings.REVOKE_CONFIRM), s(SusStrings.REVOKE_SWITCH), s(SusStrings.REVOKE_DO)) {
      SusPeersStore.sendRevocation(endpoints, notice) { sent -> UI.showToast(s(if (one(endpoints.size)) SusStrings.REVOKE_SENT_ONE else SusStrings.REVOKE_SENT, sent, endpoints.size), Toast.LENGTH_LONG) }
    }
  }

  // ---------------------------------------------------------------- loading

  override fun load() {
    loadWithLog(Peers.PEERS) { o ->
      SusPeersStore.keepEndpoints(context(), runCatching { o.asMap() }.getOrNull())
      tryPending()
    }
    if (pendingCode != null) SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) tryPending() }
    api("GET", Peers.CARDS) { o ->
      val a = o.optJSONArray("cards")
      cards = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
      rebuild()
    }
  }

  /**
   * A link's invite, once the log is verified and the page is on screen: while the page is still sliding in, the
   * navigation stack is locked and Telegram X drops the "whose Suslik" sheet without a word, so it waits for [onFocus].
   */
  private fun tryPending() {
    val code = pendingCode ?: return
    if (log()?.verified() != true || !isFocused || isStackLocked) return
    pendingCode = null
    UI.post { if (!isDestroyed) accept(code) }
  }

  override fun onFocus() {
    super.onFocus()
    tryPending()
  }

  companion object {
    /** suslik://peer#&lt;code&gt; (or ?c=, or Suslik Exp's scheme): Connected Susliks, accepting that invite. */
    @JvmStatic
    fun open(activity: org.thunderdog.challegram.MainActivity, code: String?) {
      val c = SusPeersController(activity, activity.currentTdlib())
      c.pendingCode = code
      activity.navigation()?.navigateTo(c)
    }
  }
}
