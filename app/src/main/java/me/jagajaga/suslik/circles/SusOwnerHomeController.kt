/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.OwnerHome
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusChipsView
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

/** A page where he signs his name for askers or his home time zone. */
abstract class SusOwnerPage(context: Context, tdlib: Tdlib) : SusCirclesBase(context, tdlib) {
  /** Signs [name], [zone] or both (null: not this one) in one envelope; [done] also when that is what the log has. */
  protected fun saveOwner(name: String?, zone: String?, done: () -> Unit) {
    val log = SusCirclesStore.log(context()) ?: return
    val s = try { OwnerHome.save(log, name, java.util.Locale.getDefault().language, zone) } catch (e: RuntimeException) {
      return SusCirclesStore.sayRefused(context(), e)
    } ?: return done()
    save(w("save").orEmpty(), s) { done() }
  }
}

/**
 * The two things no answer is drafted without: the name a friend sees and his home time zone. The last step of setting
 * circles up, and where the prompts over Asks lead. One Save signs what is asked here in one envelope and is grey until
 * all of it is filled in; nothing is filled in for him, the phone's own time zone is a row to tap.
 *
 * [setUp]: the one-tap set-up's step 3 (design 06), where both are filled in for him and each says where it came from:
 * the name he has in Suslik, or the card he picked in Contacts (the system's picker; the app reads no contacts of its
 * own), and the phone's own time zone. He can change either; one Finish signs both.
 */
// feature: circles.settings
class SusOwnerHomeController(context: Context, tdlib: Tdlib, private val ask: Ask, private val setUp: Boolean = false) : SusOwnerPage(context, tdlib) {
  /** What the page asks for; [BOTH] leaves out what is signed already, and may be put off. */
  enum class Ask { NAME, ZONE, BOTH }

  override fun getId(): Int = R.id.controller_suslikOwnerHome
  override fun getName(): CharSequence = w(when (ask) {
    Ask.NAME -> "displayName"
    Ask.ZONE -> "homeTimeZone"
    Ask.BOTH -> "title.state"
  }).orEmpty()

  /** What is asked, settled once the log is here: a refresh behind the page takes no field away from under his fingers. */
  private var asked: Ask? = null

  private val phone: String? = Zones.phone()
  private var zone: String? = null
  private val name by lazy { ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikOwnerName, 0, w("displayName").orEmpty()).setStringValue("") }

  private val named: Boolean get() = OwnerHome.name(name.stringValue).isNotEmpty()

  /** Where the name in the field came from, while it is that (the set-up's step 3): his Suslik name, a contact's card, or none. */
  private enum class From { SUSLIK, CONTACTS }
  private var from: From? = null
  private var filledFrom: String? = null

  /** The name as it came, and where from; an edit makes it his own, and the line under it says nothing of where. */
  private fun prefill(value: String, source: From) {
    val n = OwnerHome.name(value)
    if (n.isEmpty()) return
    from = source
    filledFrom = n
    setField(name, n)
    saveOn = filled()
    rebuild()
  }

  /** The line under the name: where it came from while it is that, else how to fill it (always a line: it changes in place). */
  private fun nameLine(): String? = when {
    from == From.SUSLIK && name.stringValue == filledFrom -> said("you.fromSuslik")
    from == From.CONTACTS && name.stringValue == filledFrom -> said("you.fromContacts")
    else -> said("you.typeIt")
  }

  private fun nameLineRow(line: String): ListItem = textBlock(R.id.btn_suslikOwnerNameLine, line, "", wide = true)

  // ---------------------------------------------------------------- the set-up's header: step 3 of 3

  private var headerCell: org.thunderdog.challegram.navigation.DoubleHeaderView? = null

  override fun getCustomHeaderCell(): View? = if (!setUp) null else headerCell ?: org.thunderdog.challegram.navigation.DoubleHeaderView(context()).also {
    it.setThemedTextColor(this)
    it.initWithMargin(org.thunderdog.challegram.tool.Screen.dp(16f), true)
    it.setTitle(said("setup.title").orEmpty())
    it.setSubtitle(said("setup.step", "n" to "3", "total" to "3").orEmpty())
    headerCell = it
  }

  /** Everything asked here is filled in. */
  private fun filled(): Boolean = when (asked) {
    null -> false
    Ask.NAME -> named
    Ask.ZONE -> zone != null
    Ask.BOTH -> named && zone != null
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (answer == null) return@buildList
    val what = asked ?: (if (ask == Ask.BOTH) missing(context()) else ask).also { asked = it; if (setUp) filledIn() } ?: return@buildList
    if (setUp) return@buildList setUpRows(what)
    if (what != Ask.ZONE) {
      // the field stays the same row, its label follows the words: the phone's copy may be in the language he had before
      name.setString(w("displayName").orEmpty())
      addCard(listOf(name))
      text(w("displayName.unset"))
    }
    if (what != Ask.NAME) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      val lang = cw.lang
      addCard(listOfNotNull(
        w("homeTimeZone")?.let {
          row(R.id.btn_suslikOwnerZone, R.drawable.baseline_public_24, it, zone?.let { z -> Zones.line(z, lang) } ?: w("homeTimeZone.unset"), if (zone == null) SusMemoryRows.AMBER else SusMemoryRows.BLUE)
        },
        phone?.takeIf { it != zone }?.let { z ->
          cw.get("homeTimeZone.phone")?.let { row(R.id.btn_suslikOwnerPhoneZone, R.drawable.baseline_device_android_24, it, Zones.line(z, lang), SusMemoryRows.GREEN) }
        },
      ))
    }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      saveRow(),
      if (ask == Ask.BOTH) w("later")?.let { button(R.id.btn_suslikOwnerLater, R.drawable.baseline_schedule_24, it, SusMemoryRows.GREY) } else null,
    ))
  }

  /**
   * Design 06: "How people see you", the name (from where it came, and Pick from contacts) and the time zone in one card,
   * what the zone is for, and Finish.
   */
  private fun MutableList<ListItem>.setUpRows(what: Ask) {
    said("you.title")?.let { addHeader(it) }
    val card = ArrayList<ListItem>()
    if (what != Ask.ZONE) {
      name.setString(said("you.name").orEmpty())
      card += name
      nameLine()?.let { card += nameLineRow(it) }
      said("you.pick")?.let { card += chipsRow(R.id.btn_suslikOwnerPick, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_perm_contact_calendar_24, it) to { pickContact() }))) }
    }
    if (what != Ask.NAME) said("you.zone")?.let { label ->
      val z = zone
      val line = when {
        z == null -> w("homeTimeZone.unset")
        z == phone -> said("you.zone.phone", "city" to Zones.city(z, cw.lang), "offset" to Zones.offset(z, cw.lang))
        else -> Zones.line(z, cw.lang)
      }
      card += row(R.id.btn_suslikOwnerZone, R.drawable.baseline_public_24, label, line, if (z == null) SusMemoryRows.AMBER else SusMemoryRows.BLUE)
    }
    addCard(card)
    if (what != Ask.NAME) text(said("you.zone.text"))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(saveRow()))
  }

  /** The set-up fills both in, once: the name he has in Suslik, and the phone's own time zone. */
  private fun filledIn() {
    if (zone == null) zone = phone
    tdlib.myUser()?.let { u -> listOf(u.firstName, u.lastName).filter { it.isNotBlank() }.joinToString(" ") }?.takeIf { it.isNotBlank() }?.let { n ->
      if (name.stringValue.isNullOrEmpty()) {
        from = From.SUSLIK
        filledFrom = OwnerHome.name(n)
        name.setStringValue(filledFrom)
      }
    }
    saveOn = filled()
  }

  /** The system's own contact picker: he picks his card, and its name comes back (no contacts permission: the picker grants that one card). */
  private fun pickContact() {
    val activity = context() as? org.thunderdog.challegram.BaseActivity ?: return
    activity.putActivityResultHandler(REQUEST_CONTACT) { _, resultCode, data ->
      val uri = data?.data
      if (resultCode != android.app.Activity.RESULT_OK || uri == null || isDestroyed) return@putActivityResultHandler
      val picked = runCatching {
        activity.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      }.getOrNull()
      picked?.let { prefill(it, From.CONTACTS) }
    }
    try {
      activity.startActivityForResult(android.content.Intent(android.content.Intent.ACTION_PICK, android.provider.ContactsContract.Contacts.CONTENT_URI), REQUEST_CONTACT)
    } catch (e: android.content.ActivityNotFoundException) {
      activity.putActivityResultHandler(REQUEST_CONTACT, null)
    }
  }

  private fun saveRow(): ListItem? = (if (setUp) said("you.finish") else w("save"))?.let { save ->
    val on = filled()
    button(R.id.btn_suslikOwnerSave, R.drawable.baseline_check_24, save, SusMemoryRows.GREEN, enabled = on)
  }

  override fun editRow(item: ListItem, edit: org.thunderdog.challegram.widget.MaterialEditTextGroup) {
    super.editRow(item, edit)
    edit.editText.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
  }

  private var saveOn = false

  /** Save follows the field in place: a rebuild would take its focus and the keyboard. */
  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    // called also while the list binds the field: the row changes after that layout, not inside it
    getRecyclerView().post {
      // the line under the name says where it came from only while it is that; his edit makes it his own
      // (in place, as Save: a rebuild would take the field's focus and the keyboard)
      if (ready && setUp) {
        val i = adapter.indexOfViewById(R.id.btn_suslikOwnerNameLine)
        val now = nameLine()
        if (i >= 0 && now != null && (adapter.items[i].data as? Text)?.block?.label != now) adapter.setItem(i, nameLineRow(now))
      }
      if (!ready || filled() == saveOn) return@post
      saveOn = filled()
      val i = adapter.indexOfViewById(R.id.btn_suslikOwnerSave)
      if (i >= 0) saveRow()?.let { adapter.setItem(i, it) }
    }
  }

  private fun pick(z: String) {
    zone = z
    saveOn = filled()
    rebuild()
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikOwnerZone -> navigateTo(SusTimeZoneController(context(), tdlib, answer, zone) { pick(it) })
      R.id.btn_suslikOwnerPhoneZone -> phone?.let { pick(it) }
      R.id.btn_suslikOwnerSave -> if (filled()) saveOwner(OwnerHome.name(name.stringValue).takeIf { asked != Ask.ZONE }, zone.takeIf { asked != Ask.NAME }) { navigateBack() }
      R.id.btn_suslikOwnerLater -> navigateBack()
    }
  }

  override fun load() = loadWithLog(Circles.SETTINGS) { }

  override fun onFocus() {
    super.onFocus()
    destroyStackItemByIdExcludingLast(R.id.controller_suslikCirclesEnrol)   // Back leaves the set-up, which is done
  }

  companion object {
    private const val REQUEST_CONTACT = 0x5A72

    /** Whether something is missing that no answer is drafted without, and this phone may sign it. */
    fun needed(c: Context): Boolean = missing(c) != null

    /** What of the two is neither signed nor on its way; null when nothing is, or this phone may not sign it. */
    fun missing(c: Context): Ask? {
      val log = SusCirclesStore.log(c)?.takeIf { it.verified() } ?: return null
      if (SusCirclesStore.suspended(c) || SusCirclesStore.deviceState(c) != CircleLog.DeviceState.APPROVER) return null
      val going = SusCirclesStore.outbox(c)?.items().orEmpty()
      val name = OwnerHome.needsName(log, going)
      val zone = OwnerHome.needsZone(log, going)
      return if (name && zone) Ask.BOTH else if (name) Ask.NAME else if (zone) Ask.ZONE else null
    }
  }
}

/** A zone as he knows it: its city in his language and its offset today, from the system's own data. */
internal object Zones {
  /** The phone's own zone, when it names a place. */
  fun phone(): String? = java.util.TimeZone.getDefault().id.takeIf { OwnerHome.known(it) }

  /** Two names of one zone ("Asia/Calcutta", "Asia/Kolkata"). */
  fun same(a: String, b: String?): Boolean = a == b || b != null && canonical(a) == canonical(b)

  /** The system's own names of zones, from Android 7 on; before it a zone goes by its id. */
  private fun named() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N

  private fun canonical(zone: String): String = if (named()) android.icu.util.TimeZone.getCanonicalID(zone) ?: zone else zone

  fun city(zone: String, lang: String): String =
    // the system's data goes by its own canonical id, the list by the tz database's
    if (!named()) OwnerHome.city(zone)
    else android.icu.text.TimeZoneNames.getInstance(android.icu.util.ULocale(lang)).getExemplarLocationName(canonical(zone))?.takeIf { it.isNotBlank() } ?: OwnerHome.city(zone)

  fun offset(zone: String, lang: String): String {
    val ms = java.util.TimeZone.getTimeZone(zone).getOffset(System.currentTimeMillis())
    if (!named()) return java.text.SimpleDateFormat("ZZZZ", java.util.Locale(lang)).apply { timeZone = java.util.TimeZone.getTimeZone(zone) }.format(java.util.Date())
    return android.icu.text.TimeZoneFormat.getInstance(android.icu.util.ULocale(lang)).formatOffsetShortLocalizedGMT(ms)
  }

  /** "Lisbon, GMT+1"; the bare id of one this phone does not know (signed on another device). */
  fun line(zone: String, lang: String): String = if (OwnerHome.known(zone)) city(zone, lang) + ", " + offset(zone, lang) else zone
}

/**
 * The home time zone's list: the phone's own on top as such, then every zone of the tz database by its city, with the
 * header's search. [picked] takes the one he taps; without it the page signs it itself.
 */
// feature: circles.settings
class SusTimeZoneController(context: Context, tdlib: Tdlib, words: JSONObject?, private val now: String?, private val picked: ((String) -> Unit)? = null) : SusOwnerPage(context, tdlib), Menu {
  init {
    answer = words
  }

  override fun getId(): Int = R.id.controller_suslikTimeZone
  override fun getName(): CharSequence = w("homeTimeZone").orEmpty()
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  private var query = ""
  private val phone: String? = Zones.phone()

  private val zones: List<Pair<String, String>> by lazy {
    val order = java.text.Collator.getInstance(java.util.Locale.forLanguageTag(cw.lang))
    OwnerHome.zones().map { it to Zones.city(it, cw.lang) }.sortedWith { a, b -> order.compare(a.second, b.second) }
  }

  private fun zone(id: String, title: String, lines: String): ListItem {
    val on = id == now
    return row(R.id.btn_suslikTimeZone, if (on) R.drawable.baseline_check_24 else R.drawable.baseline_public_24, title, lines, if (on) SusMemoryRows.GREEN else SusMemoryRows.BLUE, id)
  }

  private fun zone(z: Pair<String, String>) = zone(z.first, z.second, z.first.replace('_', ' ') + ", " + Zones.offset(z.first, cw.lang))

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val top = if (query.isEmpty()) listOfNotNull(
      phone?.let { p -> cw.get("homeTimeZone.phone")?.let { zone(p, it, Zones.line(p, cw.lang)) } },
      now?.takeIf { it != phone }?.let { if (OwnerHome.known(it)) zone(it to Zones.city(it, cw.lang)) else zone(it, Zones.city(it, cw.lang), it) },
    ) else emptyList()
    if (top.isNotEmpty()) {
      addCard(top)
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    }
    val found = zones.filter { if (query.isEmpty()) !Zones.same(it.first, phone) && it.first != now else OwnerHome.matches(it.first, it.second, query) }
    if (found.isEmpty()) add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, R.string.NothingFound))
    else addCard(found.map { zone(it) })
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_search) header.addSearchButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_search) openSearchMode()
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    show(query.trim())
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    show("")
  }

  private fun show(q: String) {
    if (q == query) return
    query = q
    rebuild()
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikTimeZone) return
    val zone = payload(v.tag as? ListItem) as? String ?: return
    val pick = picked
    when {
      pick != null -> {
        pick(zone)
        navigateBack()
      }
      zone == now -> navigateBack()
      else -> saveOwner(null, zone) { navigateBack() }
    }
  }

  override fun load() {}
}
