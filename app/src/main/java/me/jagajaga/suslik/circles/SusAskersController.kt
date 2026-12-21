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
import me.jagajaga.suslik.core.circles.ConfirmNumber
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.core.circles.Ticks
import me.jagajaga.suslik.ui.SusTextBlock
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/** A phone's states ([ConfirmNumber.logState], from the verified log) that are not confirmed yet: its row opens "Confirm it's {person}". */
private val UNCONFIRMED = setOf("registered", "pending", "nonce_sent")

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
    text(line(a, "text"))
    val people = a.optJSONArray("people")
    val rows = ArrayList<ListItem>()
    if (people != null) for (i in 0 until people.length()) {
      val p = people.optJSONObject(i) ?: continue
      val id = p.optString("id")
      rows += row(R.id.btn_suslikAskersPerson, R.drawable.baseline_person_24, personName(id),
        listOfNotNull(circlesLine(id) ?: w("noCircle"), line(p.optJSONObject("summary"), "line")).joinToString("\n"), SusMemoryRows.PURPLE, id)
    }
    if (rows.isEmpty()) text(line(a, "empty"))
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
    val invites = Save.invites(log, System.currentTimeMillis() + 7L * 86400000)
    if (invites.isEmpty()) return
    choose(listOf(w("reinviteAll") ?: return)) {
      save(w("reinviteAll") ?: "", Save.reinviteAll(invites), needsServer = true) { json ->
        val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (o != null && o.optString("fingerprint").isNotEmpty() && o.optString("fingerprint") != log.pinned) {
          UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
          return@save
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
 * and the invite's state, their devices (one not confirmed yet opens "Confirm it's {person}", [SusConfirmPhoneController]:
 * the number on its screen tapped here, nothing typed), Revoke, and their asks and answers. With no id it is "Invite someone new": name and circle first.
 */
// feature: askers.invite, askers.confirm, askers.revoke, circles.preview, people.asks_history
class SusAskerController(context: Context, tdlib: Tdlib, private var person: String?, madeLink: String? = null, reinvite: Boolean = false) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAsker
  override fun getName(): CharSequence = person?.let { personName(it) } ?: w("inviteNew").orEmpty()

  /** Opened to invite them again ("Confirm it's {person}" on a phone whose key can't be checked): once the page has its answer. */
  private var reinviteOnce = reinvite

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
    // their circles, all of them (circles are sets: a person may be in several), and what they get from all of them
    val circles = log.circlesOf(pe)
    addCard(listOfNotNull(
      if (me()?.optBoolean("held") == true) cw.said("hold.line")?.let { note(R.id.btn_suslikAskerHeld, it, SusTextBlock.Tone.BAD) } else null,
      (said("person.circles") ?: w("circle"))?.let { row(R.id.btn_suslikAskerCircle, R.drawable.baseline_group_24, it, circlesLine(pe) ?: w("noCircle"),
        if (circles.isEmpty() || log.blockedBy(pe).isNotEmpty()) SusMemoryRows.AMBER else SusMemoryRows.BLUE) },
    ))
    together(log, pe, circles)
    val widenings = log.widenings(pe)
    if (widenings.isNotEmpty()) {
      w("widenings")?.let { addHeader(it) }
      // a circle blocks them: none of it goes while it does (Blocked wins over everything, rule U5), so the card says
      // so first and each row is held, in grey; it goes again only once no circle blocks them
      val held = log.blockedBy(pe).isNotEmpty()
      val heldWord = if (held) said("held") else null
      addCard(listOfNotNull(if (held) said("widenings.held")?.let { note(R.id.btn_suslikAskerWideningsHeld, it, SusTextBlock.Tone.BAD) } else null) + widenings.map { r ->
        val b = r.body()
        // under "Remembered for them", shaped as the policy rows above: the intent and its precision (a contour: its
        // widen.contour line); the remove icon revokes it
        val contour = b["contour"] as? String
        val tone = if (held) SusMemoryRows.GREY else SusMemoryRows.PURPLE
        if (contour != null) row(R.id.btn_suslikAskerWidening, R.drawable.baseline_remove_circle_24,
          cw.get("widen.contour", "contour", contourName(contour, null)).orEmpty(), heldWord, tone, r)
        else row(R.id.btn_suslikAskerWidening, R.drawable.baseline_remove_circle_24, cw.intent(b["intent"] as? String ?: "").orEmpty(),
          listOfNotNull(cw.precision(b["precision"] as? String ?: "none"), heldWord).joinToString("\u00a0· "), tone, r)
      })
    }
    w("previewAsk", "person" to personName(pe))?.let { add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL)); addCard(listOf(button(R.id.btn_suslikAskerPreview, R.drawable.baseline_visibility_24, it))) }
    // can ask my Suslik: the link, a QR, the invite's state
    val p = me()
    val rows = ArrayList<ListItem>()
    val invites = p?.optJSONArray("invites")
    if (invites != null) for (i in 0 until invites.length()) invites.optJSONObject(i)?.let { inv ->
      // what became of the invite: text, nothing to tap (its link and QR are the rows that act), its grey icon in the
      // card's icon column like the rows under it
      val icon = if (inv.optString("state") == "used") R.drawable.baseline_check_circle_24 else R.drawable.baseline_schedule_24
      rows += textBlock(R.id.btn_suslikAskerInvite, null, inviteLine(inv), inv.optLong("expires_at").takeIf { it > 0 && inv.optString("state") == "not_opened" }?.let { When.day(it / 1000) }, payload = inv, icon = icon)
    }
    link?.let { l ->
      rows += linkRow(l)
      if (showQr) rows += qrRow(R.id.btn_suslikAskerQr, shown(l)) else w("qr")?.let { rows += button(R.id.btn_suslikAskerShowQr, R.drawable.xt3000_baseline_qrcode_scan_24, it) }
    }
    // a new link always signs a new asker.invite (the old token stops working): "Re-invite" once there was one
    w(Circles.inviteButtonWord(invites?.length() ?: 0))?.let { rows += button(R.id.btn_suslikAskerCanAsk, R.drawable.baseline_person_add_24, it, SusMemoryRows.GREEN) }
    if (a.optBoolean("can_invite", true).not()) line(a, "invite_refused")?.let { rows += note(R.id.btn_suslikAskerRefused, it) }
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
    // devices: one not confirmed yet opens "Confirm it's {person}"; a confirmed one can be removed
    val devices = p?.optJSONArray("devices")
    if (devices != null && devices.length() > 0) {
      w("devices")?.let { addHeader(it) }
      addCard((0 until devices.length()).mapNotNull { devices.optJSONObject(it) }.map { d ->
        // its state is the verified log's, never the server's unsigned one: a line of the server's that says otherwise
        // gives way to the word for the log's state
        val st = ConfirmNumber.logState(log, d.optString("asker"), d.optString("cred_sha256"))
        val said = if (d.optString("state") == st) line(d, "line") else w("line.device.$st")
        val (title, detail) = Circles.deviceRow(template("device.passkey"), said.orEmpty(), d.optString("cred_sha256"), d.optLong("registered_at"),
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
    val opened = inv.optLong("opened_at").takeIf { it > 0 }?.let { arrayOf("date" to When.day(it / 1000)) }.orEmpty()
    return w("line.invite." + inv.optString("state"), *opened) ?: line(inv, "line", *opened).orEmpty()
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val log = SusCirclesStore.log(context()) ?: return
    when (v.id) {
      R.id.btn_suslikAskerNew -> ask(w("name") ?: return, "", needed = true) { name ->
        if (name.isEmpty()) return@ask false
        pickCircle(log) { circle -> create(name, circle) }
        true
      }
      R.id.btn_suslikAskerCircle -> person?.let { pickCircles(log, it) }
      R.id.btn_suslikAskerWidening -> (payload(item) as? me.jagajaga.suslik.core.circles.Chains.Record)?.let { r ->
        save(w("revoke") ?: "", Save.change(Circles.unwiden(log, r), person.orEmpty()))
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
        val remove = Save.removePerson(log, pe) ?: return
        confirm(personName(pe), w("removePerson") ?: return, R.drawable.baseline_delete_24) {
          save(w("removePerson") ?: "", remove)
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

  /**
   * What [pe] gets from all their circles together (the senders' union, [Ticks.together]): each kind of data and each
   * of his parts that any of their circles has on, at the finest level any has it, in the registry's words. Said
   * plainly instead when there is nothing: in no circle (their questions wait), or on a list that shares nothing, which
   * blocks them from every circle ("In a circle that shares nothing (Blocked): gets nothing from any circle").
   */
  private fun MutableList<ListItem>.together(log: me.jagajaga.suslik.core.circles.CircleLog, pe: String, circles: List<String>) {
    // the Russian one is longer than a line at 720 and at 1080 (review of #81): it wraps, never ends in "…"
    said("person.together")?.let { addHeader(it, wrap = true) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val blocked = log.blockedBy(pe)
    if (circles.isEmpty() || blocked.isNotEmpty()) {
      val why = if (blocked.isNotEmpty()) said("person.blocked", "circles" to blocked.joinToString(", ") { circleName(it).orEmpty() }) else said("person.noCircle")
      why?.let { addCard(listOf(note(R.id.btn_suslikAskerBlocked, it, if (blocked.isNotEmpty()) SusTextBlock.Tone.BAD else SusTextBlock.Tone.PLAIN, wide = true))) }
      return
    }
    val lang = cw.lang
    val contours = log.contours()
    val t = Ticks.together(circles.map { log.ticks(it) })
    val rows = Ticks.kinds("kind").mapNotNull { k ->
      val v = t.levels[k]?.takeIf { Ticks.on(it) } ?: return@mapNotNull null
      Ticks.levelWord(lang, k, v)?.let { level -> Ticks.kindWord(lang, k)?.let { textBlock(R.id.btn_suslikAskerTogether, it, level, wide = true) } }
    } + t.parts.filter { (p, v) -> Ticks.on(v) && Ticks.shareable(p, contours) }.mapNotNull { (p, v) ->
      Ticks.levelWord(lang, Ticks.partKind(p, contours), v)?.let { textBlock(R.id.btn_suslikAskerTogether, contourName(p, null), it, wide = true) }
    }
    if (rows.isEmpty()) said("person.nothingOn")?.let { addCard(listOf(note(R.id.btn_suslikAskerTogether, it, wide = true))) }
    else addCard(rows)
  }

  /**
   * Their circles, ticked in one sheet (none: they get nothing, and their questions wait). Someone in no circle yet is
   * placed (their waiting questions are drafted then); anyone else's lists change together, and joining a circle voids
   * what was remembered for them (listed on this page first).
   */
  private fun pickCircles(log: me.jagajaga.suslik.core.circles.CircleLog, pe: String) {
    val ids = log.circles()
    if (ids.isEmpty()) return
    val now = log.circlesOf(pe)
    pickMany(said("person.circles") ?: w("circle") ?: return, ids.map { circleName(it).orEmpty() }, ids.map { it in now }) { chosen ->
      val want = chosen.map { ids[it] }
      val s = try {
        if (now.isEmpty()) want.takeIf { it.isNotEmpty() }?.let { Save.place(log, pe, it) } else Save.personCircles(log, pe, want)
      } catch (e: IllegalArgumentException) {
        return@pickMany SusCirclesStore.sayRefused(context(), e)
      } ?: return@pickMany
      save(w("save") ?: "", s, needsServer = now.isEmpty())
    }
  }

  /** A new person in the front desk's own records: person.name (changes) and their circle (release), one Save. */
  private fun create(name: String, circle: String?) {
    val log = SusCirclesStore.log(context()) ?: return
    val id = Circles.newId("pe_")
    save(w("save") ?: name, Save.newPerson(log, id, name, circle)) {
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
    save(w("invite") ?: "", Save.invite(pe, inv), needsServer = true) { json ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      val h = o?.optString("host")?.ifEmpty { null } ?: host
      // the fingerprint the server names must be the one this device pinned; the link carries ours
      if (o != null && o.optString("fingerprint").isNotEmpty() && o.optString("fingerprint") != log.pinned) {
        UI.showToast(cw.get("genesis.mismatch").orEmpty(), Toast.LENGTH_LONG)
        return@save
      }
      link = inv.link(h, log.pinned, linkName.stringValue)
      showQr = true
      load()
    }
  }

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
      // a phone the log has not confirmed: "Confirm it's {person}" by the number on its screen, with removing it there too
      if (ConfirmNumber.logState(log, asker, credSha) in UNCONFIRMED) return confirmPhone(asker, credSha, credPub)
      w("removeDevice")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceRevoke, label, ViewController.OptionColor.RED, R.drawable.baseline_delete_24) { revokeDevice(log, label, asker, credSha) } }
    }
    if (options.isEmpty()) return
    val (title, _) = Circles.deviceRow(template("device.passkey"), line(d, "line").orEmpty(), d.optString("cred_sha256"), d.optLong("registered_at"),
      When.nowSeconds(), When.local())
    val header = listOf(title, line(d, "line").orEmpty()).filter { it.isNotEmpty() }.distinct().joinToString("\n")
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
    save(label, Save.removeDevice(log, asker, credSha))
  }

  /** "Confirm it's {person}" ([SusConfirmPhoneController]): nothing typed; its screen sends that phone a number at his tap. */
  private fun confirmPhone(asker: String, credSha: String, credPub: String?) {
    navigateTo(SusConfirmPhoneController(context(), tdlib, asker, credSha, credPub))
  }

  /** "What would Dana get for…?": a question he types, signed as a preview text leaf; needs the server; nothing is sent. */
  private fun preview() {
    val pe = person ?: return
    ask(w("previewAsk", "person" to personName(pe)) ?: return, "") { text ->
      if (text.isEmpty()) return@ask false
      val ask = Circles.previewAsk(text, java.util.Locale.getDefault().language, java.util.TimeZone.getDefault().id)
      signed(w("preview") ?: "", "POST", Circles.PEOPLE + "/" + pe + "/preview", pe, needsServer = true, done = { json ->
        json?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { navigateTo(SusAskPreviewController(context(), tdlib, it, answer)) }
      }) { it.text("preview", Circles.textLeaf(Proto.askSha256(ask)), mapOf("ask" to ask)) }
      true
    }
  }

  override fun load() = loadWithLog(Circles.ASKERS) {
    SusCirclesStore.keepAskers(context(), it)
    if (reinviteOnce) {
      reinviteOnce = false
      SusCirclesStore.log(context())?.let { log -> invite(log) }
    }
  }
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
    val lead = line(preview, "text")
    lead?.let { text(it) }
    val noteSaid = lead != null && w("previewNothingSent")?.let { lead.startsWith(it) } == true
    val item = JSONObject().put("card", preview.optJSONObject("card") ?: return@buildList)
    val c = me.jagajaga.suslik.core.circles.AskCard.verify(item, SusCirclesStore.log(context()), SusCirclesStore.keys(context()), System.currentTimeMillis(), SusCirclesStore.today())
    if (c.waitsForLog(SusCirclesStore.logFailure != null)) {
      addCard(listOf(note(R.id.btn_suslikAsksCard, said("card.checking").orEmpty())))
      return@buildList
    }
    if (!c.ok()) {
      addCard(listOf(note(R.id.btn_suslikAsksCard, cw.get("card.failed").orEmpty(), me.jagajaga.suslik.ui.SusTextBlock.Tone.BAD)))
      return@buildList
    }
    val rows = ArrayList<ListItem>()
    val person = personName(c.person())
    rows += foreign(R.id.btn_suslikAsksQuestionText, person, c.questionText(), null)
    // without a draft, or with days that are not checked yet: why, as its card would say it
    if (!c.hasBody() && c.parts().isEmpty() || c.hasBody() && !c.daysChecked(System.currentTimeMillis()))
      rows += note(R.id.btn_suslikAsksPart, cw.ready(c.readyCode, person))
    // what Suslik would write, as on the card; else the template's text and why there is nothing written
    val written = suggestionRows(c)
    rows += written.ifEmpty { answerRows(c, person) + listOfNotNull(suggestionState(c.suggestion())?.let { note(R.id.btn_suslikAsksBody, it) }) }
    warningRow(c, person)?.let { rows += it }
    if (written.isEmpty()) rows += leftOutRows(c)
    addCard(rows)
    if (!noteSaid) w("previewNothingSent")?.let { text(it) }
  }

  override fun onClick(v: View) {}

  /** The card verifies against the replayed log: bring it up to date first. */
  override fun load() = SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
}

/** A person's asks and answers: the sealed history, opened here with the audit keys. */
// feature: people.asks_history
class SusAskerHistoryController(context: Context, tdlib: Tdlib, private val person: String) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAskerHistory

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val rows = ArrayList<ListItem>()
    // what was asked is someone else's words, what went out is his: told apart by their icon and tile, as on a card
    for (it in me.jagajaga.suslik.core.circles.AskHistory.open(SusCirclesStore.auditSeeds(context()), a.optJSONArray("items"))) {
      rows += row(R.id.btn_suslikAskerHistoryItem, if (it.question) R.drawable.baseline_format_quote_close_24 else R.drawable.baseline_send_24,
        me.jagajaga.suslik.core.circles.AskText.foreign(it.text), When.day(it.atMs / 1000), if (it.question) SusMemoryRows.GREY else SusMemoryRows.BLUE)
    }
    if (rows.isEmpty()) text(line(a, "empty") ?: w("empty.history") ?: line(a, "text"))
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
