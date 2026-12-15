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
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Settings ▸ Circles ▸ People who can ask (§15.1, feature askers.list): everyone the front desk knows, people who exist
 * only in its own records included, each opening the same person page; and "Invite someone new".
 */
// feature: askers.list, askers.invite, askers.reinvite
class SusAskersController(context: Context, tdlib: Tdlib, demoReinvited: Map<String, String>? = null) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAskers

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    banners()
    text(a.optString("text"))
    val people = a.optJSONArray("people")
    val rows = ArrayList<ListItem>()
    if (people != null) for (i in 0 until people.length()) {
      val p = people.optJSONObject(i) ?: continue
      val id = p.optString("id")
      val circle = SusCirclesStore.log(context())?.circleOf(id)
      rows += row(R.id.btn_suslikAskersPerson, R.drawable.baseline_person_24, personName(id),
        listOfNotNull(circleName(circle) ?: w("noCircle"), p.optJSONObject("summary")?.optString("line")).joinToString("\n"), SusMemoryRows.PURPLE, id)
    }
    if (rows.isEmpty()) text(a.optString("empty"))
    w("inviteNew")?.let { rows += button(R.id.btn_suslikAskersInvite, R.drawable.baseline_person_add_24, it, SusMemoryRows.GREEN) }
    if (!a.optBoolean("can_invite", true)) text(a.optString("invite_refused"), true)
    addCard(rows)
    // after a reset or a changed address: one new invite per person who had one, each link shown on their page
    val log = SusCirclesStore.log(context())
    if (reinvited.isNotEmpty()) {
      // desk-core's words have no heading for it (sendAgain left them in #140): the card stands on its own
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      // the link's start only (its token and fingerprint are a wall of characters here): the person's page shows it whole
      addCard(reinvited.map { (pe, link) -> row(R.id.btn_suslikAskersReinvited, R.drawable.baseline_link_24, personName(pe), linkStart(link), SusMemoryRows.GREEN, pe) })
    } else if (log != null && a.optBoolean("can_invite", true) && log.people().any { log.askersOf(it).isNotEmpty() }) {
      w("reinviteAll")?.let {
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        addCard(listOf(button(R.id.btn_suslikAskersReinvite, R.drawable.baseline_refresh_24, it, SusMemoryRows.AMBER)))
      }
    }
  }

  /**
   * The links "Re-invite everyone" made, person → link: shown here and on each person's page while this screen lives
   * (the demo's captures start with them made: SusDemoLinks).
   */
  private val reinvited = LinkedHashMap<String, String>(demoReinvited.orEmpty())

  private fun reinviteAll() {
    val log = SusCirclesStore.log(context()) ?: return
    val host = SusCirclesStore.host(context()) ?: return needsServer()
    val people = log.people().filter { log.askersOf(it).isNotEmpty() }
    if (people.isEmpty()) return
    val exp = System.currentTimeMillis() + 7L * 86400000
    val invites = people.map { it to Circles.invite(log, it, exp) }
    choose(listOf(w("reinviteAll") ?: return)) {
      signed(w("reinviteAll") ?: "", "asker.invite", invites.map { it.second.leaf }, "POST", Circles.REINVITE_ALL, "", needsServer = true) { json ->
        val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (o != null && o.optString("fingerprint").isNotEmpty() && o.optString("fingerprint") != log.pinned) {
          UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
          return@signed
        }
        val h = o?.optString("host")?.ifEmpty { null } ?: host
        reinvited.clear()
        // the owner's name goes in every link as it is: no question per person
        val name = SusCirclesStore.inviteName(context())
        for ((pe, inv) in invites) reinvited[pe] = inv.link(h, log.pinned, name)
        load()
      }
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikAskersPerson -> (payload(v.tag as? ListItem) as? String)?.let { navigateTo(SusAskerController(context(), tdlib, it)) }
      R.id.btn_suslikAskersInvite -> inviteNew(this, tdlib)
      R.id.btn_suslikAskersReinvite -> reinviteAll()
      R.id.btn_suslikAskersReinvited -> (payload(v.tag as? ListItem) as? String)?.let { pe -> navigateTo(SusAskerController(context(), tdlib, pe, reinvited[pe])) }
    }
  }

  override fun load() = loadWithLog(Circles.ASKERS) { SusCirclesStore.keepAskers(context(), it) }

  companion object {
    /**
     * "Invite someone new" (§6.1, §9.1): a name he types and a circle ("none" an explicit choice), signed as
     * person.name and circle.members; the person page opens, where "Can ask my Suslik" makes the invite.
     */
    fun inviteNew(c: SusCirclesBase, tdlib: Tdlib) {
      c.navigateTo(SusAskerController(c.context(), tdlib, null))
    }
  }
}

/**
 * People ▸ a person who can ask (§9.1, §15.1): their circle, their policy rendered by the app from the structured
 * fields with their widenings (each removable), "What would they get for…?", "Can ask my Suslik" with the link, a QR
 * and the invite's state, their devices with the commit-before-reveal confirmation (the code they read out, typed
 * here), Revoke, and their asks and answers. With no id it is "Invite someone new": name and circle first.
 */
// feature: askers.invite, askers.confirm, askers.revoke, circles.preview, people.asks_history
class SusAskerController(context: Context, tdlib: Tdlib, private var person: String?, madeLink: String? = null) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAsker
  override fun getName(): CharSequence = person?.let { personName(it) } ?: w("inviteNew").orEmpty()

  /** The invite made on this screen: its link stays here while it is unused ("Send again"). */
  private var link: String? = madeLink
  private var showQr = madeLink != null

  /**
   * The owner's name the link carries (its n), next to the link and its QR: his display name to start with; an edit
   * changes the link and the QR in place. It is the link's word only, outside the signed asker.invite: nothing is
   * signed again.
   */
  private val linkName = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikAskerLinkName, 0, "")
    .setStringValue(SusCirclesStore.inviteName(context))

  /** The link as it goes out: the one made, with the name field as it reads now. */
  private fun shown(l: String): String = Circles.withName(l, linkName.stringValue)

  /**
   * The link's row: its start (host and asker id), as on People who can ask; the rest is a wall of characters the text
   * layout can only break mid-token, and the QR under it and a tap (copy) carry it whole.
   */
  private fun linkRow(l: String): ListItem = row(R.id.btn_suslikAskerLink, R.drawable.baseline_link_24, linkStart(l), w("link"), SusMemoryRows.GREEN, shown(l))

  /** Whether he typed in the name field: until then it follows his display name (the log can come after the page). */
  private var nameEdited = false

  private fun me(): JSONObject? {
    val ps = answer?.optJSONArray("people") ?: return null
    return (0 until ps.length()).mapNotNull { ps.optJSONObject(it) }.firstOrNull { it.optString("id") == person }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val log = SusCirclesStore.log(context()) ?: return@buildList
    banners()
    val pe = person
    if (pe == null) {
      // first their name (and then their circle): the title already says what this page is for
      addCard(listOfNotNull(w("name")?.let { button(R.id.btn_suslikAskerNew, R.drawable.baseline_person_24, it, SusMemoryRows.BLUE) }))
      return@buildList
    }
    val circle = log.circleOf(pe)
    addCard(listOfNotNull(w("circle")?.let { row(R.id.btn_suslikAskerCircle, R.drawable.baseline_group_24, it, circleName(circle) ?: w("noCircle"), SusMemoryRows.BLUE) }))
    // the policy, in the app's own words, then the widenings he signed
    // one row per allowed intent, its precision under it, as the circle's page shows them
    val intents = Circles.intents(log.policy(circle)).filterValues { it != "none" }
    if (intents.isNotEmpty()) {
      w("policy")?.let { addHeader(it) }
      addCard(intents.map { (id, precision) ->
        row(R.id.btn_suslikAskerPolicy, R.drawable.baseline_help_outline_24, cw.intent(id).orEmpty(), cw.precision(precision), SusMemoryRows.GREEN, circle)
      })
    }
    val widenings = log.widenings(pe)
    if (widenings.isNotEmpty()) {
      w("widenings")?.let { addHeader(it) }
      addCard(widenings.map { r ->
        val b = r.body()
        // under "Remembered for them", shaped as the policy rows above: the intent and its precision (a contour: its
        // widen.contour line); the remove icon revokes it
        if (b["contour"] is String) row(R.id.btn_suslikAskerWidening, R.drawable.baseline_remove_circle_24,
          cw.get("widen.contour", "contour", b["contour"] as String).orEmpty(), null, SusMemoryRows.PURPLE, r)
        else row(R.id.btn_suslikAskerWidening, R.drawable.baseline_remove_circle_24, cw.intent(b["intent"] as? String ?: "").orEmpty(),
          cw.precision(b["precision"] as? String ?: "none"), SusMemoryRows.PURPLE, r)
      })
    }
    w("previewAsk", "person" to personName(pe))?.let { add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL)); addCard(listOf(button(R.id.btn_suslikAskerPreview, R.drawable.baseline_visibility_24, it))) }
    // can ask my Suslik: the link, a QR, the invite's state
    val p = me()
    val rows = ArrayList<ListItem>()
    val invites = p?.optJSONArray("invites")
    if (invites != null) for (i in 0 until invites.length()) invites.optJSONObject(i)?.let { inv ->
      rows += row(R.id.btn_suslikAskerInvite, R.drawable.baseline_link_24, inviteLine(inv), inv.optLong("expires_at").takeIf { it > 0 && inv.optString("state") == "not_opened" }?.let { When.day(it / 1000) },
        if (inv.optString("state") == "used") SusMemoryRows.GREEN else SusMemoryRows.BLUE, inv)
    }
    link?.let { l ->
      rows += linkRow(l)
      if (showQr) rows += qrRow(R.id.btn_suslikAskerQr, shown(l)) else w("qr")?.let { rows += button(R.id.btn_suslikAskerShowQr, R.drawable.xt3000_baseline_qrcode_scan_24, it) }
    }
    // a new link always signs a new asker.invite (the old token stops working): "Re-invite" once there was one
    w(Circles.inviteButtonWord(invites?.length() ?: 0))?.let { rows += button(R.id.btn_suslikAskerCanAsk, R.drawable.baseline_person_add_24, it, SusMemoryRows.GREEN) }
    if (a.optBoolean("can_invite", true).not()) a.optString("invite_refused").takeIf { it.isNotEmpty() }?.let { rows += row(R.id.btn_suslikAskerRefused, R.drawable.baseline_info_24, it, null, SusMemoryRows.GREY) }
    w("canAsk")?.let { addHeader(it) }
    // over the link and its QR, the name they carry: the field once its words are here (invite.name_label), its note
    // right under it; the link carries the name either way
    if (link != null) w("invite.name_label")?.let { label ->
      if (!nameEdited) linkName.setStringValue(SusCirclesStore.inviteName(context()))
      linkName.setString(label)
      addCard(listOf(linkName))
      w("invite.name_note")?.let { addNote(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    }
    addCard(rows)
    // devices: confirm by the code they read out; revoke
    val devices = p?.optJSONArray("devices")
    if (devices != null && devices.length() > 0) {
      w("devices")?.let { addHeader(it) }
      addCard((0 until devices.length()).mapNotNull { devices.optJSONObject(it) }.map { d ->
        val st = d.optString("state")
        val (title, detail) = Circles.deviceRow(w("device.passkey"), d.optString("line"), d.optString("cred_sha256"), d.optLong("registered_at"),
          When.nowSeconds(), When.local())
        // a passkey that may have been copied (copied_at; its line says so) is red whatever its state
        row(R.id.btn_suslikAskerDevice, R.drawable.baseline_fingerprint_24, title, detail.ifEmpty { null },
          if (copied(d)) SusMemoryRows.RED else if (st == "confirmed") SusMemoryRows.GREEN else if (st == "revoked") SusMemoryRows.GREY else SusMemoryRows.AMBER, d)
      })
    }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      w("history")?.let { button(R.id.btn_suslikAskerHistory, R.drawable.baseline_history_24, it) },
      w("removePerson")?.let { button(R.id.btn_suslikAskerRevoke, R.drawable.baseline_delete_24, it, SusMemoryRows.RED) },
    ))
  }

  /** An invite's state in the answer's words, its {date} the day the first device registered from it (opened_at). */
  private fun inviteLine(inv: JSONObject): String {
    val opened = inv.optLong("opened_at").takeIf { it > 0 }?.let { When.day(it / 1000) }
    return w("line.invite." + inv.optString("state"), "date" to opened.orEmpty())?.takeIf { opened != null || !it.contains("{date}") }
      ?: inv.optString("line")
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val log = SusCirclesStore.log(context()) ?: return
    when (v.id) {
      R.id.btn_suslikAskerNew -> ask(w("name") ?: return, "") { name ->
        if (name.isEmpty()) return@ask false
        pickCircle(log) { circle -> create(name, circle) }
        true
      }
      R.id.btn_suslikAskerCircle -> pickCircle(log) { circle ->
        val pe = person ?: return@pickCircle
        val leaves = ArrayList<Map<String, Any?>>()
        // moving a person to another circle voids their widenings (listed on this page first)
        log.circleOf(pe)?.let { old -> leaves += Circles.members(log, old, log.members(old) - pe) }
        circle?.let { leaves += Circles.members(log, it, log.members(it) + pe) }
        leaves += log.widenings(pe).map { Circles.unwiden(log, it) }
        if (leaves.isNotEmpty()) signed(w("save") ?: "", "circle.members", leaves, "POST", Circles.CHANGES, pe)
      }
      R.id.btn_suslikAskerWidening -> (payload(item) as? me.jagajaga.suslik.core.circles.Chains.Record)?.let { r ->
        signed(w("revoke") ?: "", "policy.widen", listOf(Circles.unwiden(log, r)), "POST", Circles.CHANGES, person.orEmpty())
      }
      R.id.btn_suslikAskerCanAsk -> invite(log)
      R.id.btn_suslikAskerShowQr -> { showQr = true; rebuild() }
      R.id.btn_suslikAskerLink -> (payload(item) as? String)?.let { l ->
        org.thunderdog.challegram.tool.UI.copyText(l, R.string.CopiedLink)
      }
      R.id.btn_suslikAskerDevice -> (payload(item) as? JSONObject)?.let { device(log, it) }
      R.id.btn_suslikAskerPreview -> preview()
      R.id.btn_suslikAskerHistory -> person?.let { navigateTo(SusAskerHistoryController(context(), tdlib, it)) }
      R.id.btn_suslikAskerRevoke -> {
        val pe = person ?: return
        val askers = log.askersOf(pe).filter { !it.revoked }
        if (askers.isEmpty()) return
        confirm(personName(pe), w("removePerson") ?: return, R.drawable.baseline_delete_24) {
          signed(w("removePerson") ?: "", "asker.revoke", askers.map { Circles.revoke(log, it.id, null) }, "DELETE", Circles.ASKERS + "/" + askers.first().id, pe, direct = true)
        }
      }
    }
  }

  override fun editRow(item: ListItem, edit: org.thunderdog.challegram.widget.MaterialEditTextGroup) {
    super.editRow(item, edit)
    if (item.id == R.id.edit_suslikAskerLinkName) edit.editText.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
  }

  /** The name edited: the link row and the QR follow in place (a rebuild would take the field's focus and keyboard). */
  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    if (id != R.id.edit_suslikAskerLinkName) return
    // the list binding the field calls this with the value it already has: only his typing counts as an edit
    if (text != SusCirclesStore.inviteName(context())) nameEdited = true
    // called also while the list binds the field: the rows change after that layout, not inside it
    getRecyclerView().post {
      val l = link ?: return@post
      if (!ready) return@post
      adapter.indexOfViewById(R.id.btn_suslikAskerLink).takeIf { it >= 0 }?.let { adapter.setItem(it, linkRow(l)) }
      adapter.indexOfViewById(R.id.btn_suslikAskerQr).takeIf { it >= 0 }?.let { adapter.setItem(it, qrRow(R.id.btn_suslikAskerQr, shown(l))) }
    }
  }

  private fun pickCircle(log: me.jagajaga.suslik.core.circles.CircleLog, picked: (String?) -> Unit) {
    val ids = log.circles()
    val titles = ids.map { circleName(it).orEmpty() } + listOfNotNull(w("noCircle"))
    if (titles.size > 6) {
      pickOne(w("circle") ?: "", titles, -1) { i -> picked(ids.getOrNull(i)) }
    } else choose(titles) { i -> picked(ids.getOrNull(i)) }
  }

  /** A new person in the front desk's own records: person.name (changes) and their circle (release), one Save. */
  private fun create(name: String, circle: String?) {
    val log = SusCirclesStore.log(context()) ?: return
    val id = Circles.newId("pe_")
    val n = Circles.personName(log, id, name)
    val leaves = ArrayList<Map<String, Any?>>(listOf(n.leaf))
    circle?.let { leaves += Circles.members(log, it, log.members(it) + id) }
    log.putContent(n.hash, name)
    signed(w("save") ?: name, "person.name", leaves, "POST", Circles.PEOPLE, id, extra = mapOf("content" to mapOf(n.hash to n.row))) {
      person = id
      retitle()
      load()
    }
  }

  /** "Can ask my Suslik": the app picks the asker id and the 128-bit token (kept here, never sent), signs asker.invite. */
  private fun invite(log: me.jagajaga.suslik.core.circles.CircleLog) {
    val pe = person ?: return
    val host = SusCirclesStore.host(context())
    if (host == null || answer?.optBoolean("can_invite", true) == false) {
      UI.showToast(answer?.optString("invite_refused")?.ifEmpty { null } ?: w("needsServer").orEmpty(), Toast.LENGTH_LONG)
      return
    }
    val inv = Circles.invite(log, pe, System.currentTimeMillis() + 7L * 86400000)
    signed(w("invite") ?: "", "asker.invite", listOf(inv.leaf), "POST", Circles.INVITES, pe, needsServer = true) { json ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      val h = o?.optString("host")?.ifEmpty { null } ?: host
      // the fingerprint the server names must be the one this device pinned; the link carries ours
      if (o != null && o.optString("fingerprint").isNotEmpty() && o.optString("fingerprint") != log.pinned) {
        UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
        return@signed
      }
      link = inv.link(h, log.pinned, linkName.stringValue)
      showQr = true
      load()
    }
  }

  /**
   * A device: registered (record its key hash first: asker.pending, then the nonce: asker.nonce), nonce sent (type the
   * code they read out; it must be confirmation_code(cred_pub, asker, nonce)), or revoke.
   */
  /** One action of a device's menu: its id, words, colour (Telegram X's OptionColor) and icon. */
  private class DeviceAction(val id: Int, val label: String, val color: Int, val icon: Int, val run: () -> Unit)

  /**
   * A device's actions in Telegram X's option sheet, as the app's other item menus (a voice sample, a file): headed by
   * the device it acts on, its row's title and its state line ("Passkey · added 11 Dec" / "Sign-in refused: this
   * passkey may have been copied"); removing it red.
   */
  private fun device(log: me.jagajaga.suslik.core.circles.CircleLog, d: JSONObject) {
    val asker = d.optString("asker")
    val credSha = d.optString("cred_sha256")
    val credPub = d.opt("cred_pub") as? String
    val options = ArrayList<DeviceAction>()
    // a copied passkey: revoke it, or invite the person again (either clears the flag); nothing to confirm
    if (copied(d)) {
      w("revoke")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceRevoke, label, ViewController.OptionColor.RED, R.drawable.baseline_delete_24) { revokeDevice(log, label, asker, credSha) } }
      w("asker.reinvite")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceReinvite, label, ViewController.OptionColor.NORMAL, R.drawable.baseline_person_add_24) { invite(log) } }
    } else {
      when (d.optString("state")) {
        "registered" -> w("confirmDevice")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceConfirm, label, ViewController.OptionColor.NORMAL, R.drawable.baseline_check_circle_24) {
          if (credPub == null || Proto.credHash(credPub) != credSha) UI.showToast(w("cannotConfirm").orEmpty(), Toast.LENGTH_LONG)
          else {
            val pending = Circles.pending(log, asker, credSha)
            val nonce = Proto.b64u(Proto.random(8))
            val n = Circles.nonce(log, asker, credSha, nonce, System.currentTimeMillis(), log.version("askers", asker) + 1)
            signed(label, "asker.pending", listOf(pending, n), "POST", Circles.ASKERS + "/" + asker + "/nonce", asker)
          }
        } }
        "pending", "nonce_sent" -> w("typeCode")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceCode, label, ViewController.OptionColor.NORMAL, R.drawable.baseline_keyboard_24) { typeCode(log, asker, credSha, credPub) } }
      }
      w("removeDevice")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceRevoke, label, ViewController.OptionColor.RED, R.drawable.baseline_delete_24) { revokeDevice(log, label, asker, credSha) } }
    }
    if (options.isEmpty()) return
    val (title, _) = Circles.deviceRow(w("device.passkey"), d.optString("line"), d.optString("cred_sha256"), d.optLong("registered_at"),
      When.nowSeconds(), When.local())
    val header = listOf(title, d.optString("line")).filter { it.isNotEmpty() }.distinct().joinToString("\n")
    showOptions(header, options.map { it.id }.toIntArray(), options.map { it.label }.toTypedArray(), options.map { it.color }.toIntArray(),
      options.map { it.icon }.toIntArray()) { _, id ->
      options.firstOrNull { it.id == id }?.run?.invoke()
      true
    }
  }

  /** The demo captures (demo-circles-open-tomasCopied): the copied passkey's row brought into view and tapped, Revoke and Re-invite open. */
  fun demoTapCopied(): Boolean {
    val log = SusCirclesStore.log(context()) ?: return false
    val devices = me()?.optJSONArray("devices") ?: return false
    val d = (0 until devices.length()).mapNotNull { devices.optJSONObject(it) }.firstOrNull { copied(it) } ?: return false
    val i = adapter.items.indexOfFirst { (it.data as? Tile)?.payload === d || (it.data as? SusMemoryRows.Info)?.payload === d }
    if (i >= 0) (getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(i, org.thunderdog.challegram.tool.Screen.dp(12f))
    device(log, d)
    return true
  }

  /** GET /askers flags a device whose passkey may have been copied with copied_at (null or absent: not flagged). */
  private fun copied(d: JSONObject): Boolean = d.has("copied_at") && !d.isNull("copied_at")

  private fun revokeDevice(log: me.jagajaga.suslik.core.circles.CircleLog, label: String, asker: String, credSha: String) {
    signed(label, "asker.revoke", listOf(Circles.revoke(log, asker, credSha)), "DELETE", Circles.ASKERS + "/" + asker + "?device=" + credSha, asker, direct = true)
  }

  private fun typeCode(log: me.jagajaga.suslik.core.circles.CircleLog, asker: String, credSha: String, credPub: String?) {
    val nonce = log.askers()[asker]?.nonces?.get(credSha)
    if (credPub == null || nonce == null || Proto.credHash(credPub) != credSha) {
      UI.showToast(w("cannotConfirm").orEmpty(), Toast.LENGTH_LONG)
      return
    }
    ask(w("typeCode") ?: return, "") { typed ->
      val code = typed.filter { it.isDigit() }
      if (code != Proto.confirmationCode(credPub, asker, nonce)) return@ask false
      signed(w("confirmDevice") ?: "", "asker.confirm", listOf(Circles.confirm(log, asker, credSha)), "POST", Circles.ASKERS + "/" + asker + "/confirm", asker)
      true
    }
  }

  /** "What would Dana get for…?": a question he types, signed as a preview text leaf; needs the server; nothing is sent. */
  private fun preview() {
    val pe = person ?: return
    ask(w("previewAsk", "person" to personName(pe)) ?: return, "") { text ->
      if (text.isEmpty()) return@ask false
      val ask = Circles.previewAsk(text, java.util.Locale.getDefault().language, java.util.TimeZone.getDefault().id)
      signed(w("preview") ?: "", "preview", listOf(Circles.textLeaf(Proto.askSha256(ask))), "POST", Circles.PEOPLE + "/" + pe + "/preview", pe,
        extra = mapOf("ask" to ask), needsServer = true) { json ->
        val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@signed
        navigateTo(SusAskPreviewController(context(), tdlib, o, answer))
      }
      true
    }
  }

  override fun load() = loadWithLog(Circles.ASKERS) { SusCirclesStore.keepAskers(context(), it) }
}

/** A preview's draft: the card desk-core drafted for the question he typed, verified like any card; nothing was sent. */
// feature: circles.preview
class SusAskPreviewController(context: Context, tdlib: Tdlib, private val preview: JSONObject, words: JSONObject?) : SusCirclesBase(context, tdlib) {
  init {
    answer = words
  }

  override fun getId(): Int = R.id.controller_suslikAskPreview
  override fun getName(): CharSequence = preview.optString("title")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    // the answer's own line; the page ends with the "nothing is sent" note only when that line does not already say it
    val lead = preview.optString("text").ifEmpty { null }
    lead?.let { text(it) }
    val noteSaid = lead != null && w("previewNothingSent")?.let { lead.startsWith(it) } == true
    val item = JSONObject().put("card", preview.optJSONObject("card") ?: return@buildList)
    val c = me.jagajaga.suslik.core.circles.AskCard.verify(item, SusCirclesStore.log(context()), SusCirclesStore.keys(context()), System.currentTimeMillis(), SusCirclesStore.today())
    if (!c.ok()) {
      addCard(listOf(row(R.id.btn_suslikAsksCard, R.drawable.baseline_error_24, cw.get("card.failed").orEmpty(), null, SusMemoryRows.RED, negative = true)))
      return@buildList
    }
    val rows = ArrayList<ListItem>()
    rows += foreign(R.id.btn_suslikAsksQuestionText, c.questionText(), null)
    rows += answerRows(c, personName(c.person()))
    for (p in c.parts()) if (p["status"] != "draft") rows += row(R.id.btn_suslikAsksPart, R.drawable.baseline_help_outline_24,
      cw.intent(p["intent"] as? String ?: "other").orEmpty(), cw.reason(p["reason"] as? String ?: "other", personName(c.person())), SusMemoryRows.GREY)
    addCard(rows)
    if (!noteSaid) w("previewNothingSent")?.let { text(it) }
  }

  override fun onClick(v: View) {}

  /** The card verifies against the replayed log: bring it up to date first. */
  override fun load() = SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
}

/** A person's asks and answers: the sealed history, opened here with the audit key. */
// feature: people.asks_history
class SusAskerHistoryController(context: Context, tdlib: Tdlib, private val person: String) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAskerHistory

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val seed = SusApproverKey.auditSeed(context())
    val items = a.optJSONArray("items")
    val rows = ArrayList<ListItem>()
    if (items != null && seed != null) for (i in 0 until items.length()) {
      val it = items.optJSONObject(i) ?: continue
      // dCBOR {text} (or, from an older server, the text itself)
      val bytes = runCatching { me.jagajaga.suslik.core.circles.Seal.open(seed, "history", it.optString("sealed")) }.getOrNull() ?: continue
      val opened = runCatching { (me.jagajaga.suslik.core.circles.Dcbor.decode(bytes) as? Map<*, *>)?.get("text") as? String }.getOrNull() ?: String(bytes, Charsets.UTF_8)
      rows += row(R.id.btn_suslikAskerHistoryItem, R.drawable.baseline_history_24, me.jagajaga.suslik.core.circles.AskText.foreign(opened), When.day(it.optLong("at") / 1000), SusMemoryRows.GREY)
    }
    if (rows.isEmpty()) text(a.optString("empty").ifEmpty { w("empty.history") ?: a.optString("text") })
    addCard(rows)
  }

  override fun onClick(v: View) {}
  override fun load() = loadWithLog(Circles.PEOPLE + "/" + person + "/asks") {}
}

/**
 * An invite link's start for a row: the front desk's host, then an ellipsis. The rest (asker id, token, fingerprint and
 * name) is in the QR and the copy: one unbroken token, it wrapped at "#" on a phone.
 */
internal fun linkStart(link: String): String = link.removePrefix("https://").substringBefore("/#") + "/\u2026"
