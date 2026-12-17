/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Dcbor
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addHeader
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * One circle (docs/CIRCLES.md §6, §15.1): its name and whether it is urgent, its members, and its policy in two parts:
 * what its people can ask (each intent at a precision, in the app's own words for those ids) and which contours trips
 * and quotes may come from (a `never_out` contour can never be ticked). Server-generated presets fill the policy in.
 * Each Save is one signed change. Phase 3: "Answer automatically" opens the per-intent switches.
 */
// feature: circles.edit
class SusCircleController(context: Context, tdlib: Tdlib, private val circle: String) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCircle
  override fun getName(): CharSequence = circleName(circle).orEmpty()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val log = SusCirclesStore.log(context()) ?: return@buildList
    banners()
    contourNames(a.optJSONArray("contours"))
    text(line(a, "text"))
    addCard(listOfNotNull(
      w("name")?.let { row(R.id.btn_suslikCircleName, R.drawable.baseline_label_24, it, circleName(circle), SusMemoryRows.BLUE) },
      // switching it signs the circle's name again, so without a signed name there is nothing to switch
      w("urgent")?.let {
        if (Save.urgent(log, circle, true) == null) row(R.id.btn_suslikCircleUrgent, R.drawable.baseline_notifications_24, it, said("circle.nameFirst"), SusMemoryRows.GREY)
        else toggle(R.id.btn_suslikCircleUrgent, R.drawable.baseline_notifications_24, it, Toggle(log.circleUrgent(circle), SusMemoryRows.AMBER))
      },
    ))
    w("members")?.let { addHeader(it) }
    val members = log.members(circle)
    addCard(members.map { p -> row(R.id.btn_suslikCircleMember, R.drawable.baseline_person_24, personName(p), null, SusMemoryRows.PURPLE, p) } +
      listOfNotNull(w("members")?.let { button(R.id.btn_suslikCircleMembers, R.drawable.baseline_person_add_24, it) }))
    // what they can ask: every intent at its precision, in the app's words
    w("whatTheyCanAsk")?.let { addHeader(it) }
    val policy = log.policy(circle)
    val intents = Circles.intents(policy)
    val rows = ArrayList<ListItem>()
    for (i in intentsOf(a)) {
      val id = i.optString("id")
      if (!grants() && Circles.needsContours(id) && id !in intents) continue
      rows += row(R.id.btn_suslikCircleIntent, R.drawable.baseline_help_outline_24, cw.intent(id).orEmpty(), cw.precision(intents[id] ?: "none"),
        if (intents.containsKey(id)) SusMemoryRows.GREEN else SusMemoryRows.GREY, i)
    }
    addCard(rows)
    // where trips and quotes may come from
    if (grants()) w("whereFrom")?.let { addHeader(it) }
    val allowed = Circles.contours(policy)
    val cs = a.optJSONArray("contours") ?: JSONArray()
    if (grants()) addCard((0 until cs.length()).mapNotNull { cs.optJSONObject(it) }.map { c ->
      val never = c.optBoolean("never_out")
      val id = c.optString("id")
      toggle(R.id.btn_suslikCircleContour, if (never) R.drawable.baseline_lock_24 else R.drawable.baseline_label_24, contourName(id, contourHint(c)),
        Toggle(!never && id in allowed, if (never) SusMemoryRows.GREY else SusMemoryRows.GREEN, c))
    })
    val presets = a.optJSONArray("presets")
    val offered = if (presets == null) emptyList() else (0 until presets.length()).mapNotNull { presets.optJSONObject(it) }.mapNotNull { p ->
      if (grants()) p else p.optJSONObject("policy")?.let { Circles.withoutContours(it) }?.let { JSONObject().put("policy", it) }
    }
    if (offered.isNotEmpty()) {
      w("presets")?.let { addHeader(it) }
      addCard(offered.map { p ->
        // the server's name for it, else what it allows, from the policy itself; every row of it is read before it is signed
        val says = p.optJSONObject("policy")?.let { o -> runCatching { Circles.policyLines(Dcbor.map(Dcbor.fromJsonValue(o), "policy"), cw) }.getOrNull() }.orEmpty()
        row(R.id.btn_suslikCirclePreset, R.drawable.baseline_check_24, line(p, "line") ?: says.joinToString(", "), null, SusMemoryRows.BLUE, p)
      })
    }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      w("autoSwitch")?.let { button(R.id.btn_suslikCircleAuto, R.drawable.baseline_flash_auto_24, it, SusMemoryRows.PURPLE) },
      w("delete")?.let { button(R.id.btn_suslikCircleDelete, R.drawable.baseline_delete_24, it, SusMemoryRows.RED) },
    ))
  }

  /**
   * Trips and quotes come only from a contour whose name he signed, and a server that does not take those names yet sends
   * no words for them: then nothing that needs a contour is offered, in a preset neither.
   */
  private fun grants(): Boolean = w("contour.name.confirm") != null

  private fun intentsOf(a: JSONObject): List<JSONObject> = (a.optJSONArray("intents") ?: JSONArray()).let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } }

  /** The policy as signed, with one thing changed (or a preset's, read on a sheet first), as a new policy.set. */
  private fun savePolicy(intents: Map<String, String>? = null, contours: List<String>? = null, tripLeadDays: Long? = null, quotesAuto: Boolean? = null,
    read: SusCirclesStore.Read = SusCirclesStore.Read.FITS) {
    val log = SusCirclesStore.log(context()) ?: return
    val p = log.policy(circle)
    val leaf = Circles.policy(log, circle, contours ?: Circles.contours(p), intents ?: Circles.intents(p),
      tripLeadDays ?: (p?.get("trip_lead_days") as? Long) ?: 3L, quotesAuto ?: (p?.get("quotes_auto") == true))
    save(w("save") ?: "", Save.policy(circle, leaf), read = read)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val log = SusCirclesStore.log(context()) ?: return
    when (v.id) {
      R.id.btn_suslikCircleName -> ask(w("name") ?: return, log.circleName(circle).orEmpty(), needed = true) { name ->
        if (name.isEmpty()) return@ask false
        save(w("save") ?: name, Save.renameCircle(log, circle, name))
        true
      }
      R.id.btn_suslikCircleUrgent -> Save.urgent(log, circle, !log.circleUrgent(circle))?.let { save(w("save") ?: "", it) }
      R.id.btn_suslikCircleIntent -> (payload(item) as? JSONObject)?.let { i ->
        val id = i.optString("id")
        val ps = i.optJSONArray("precisions") ?: return
        val options = (0 until ps.length()).map { ps.optString(it) }.filter { grants() || !Circles.needsTrips(it) }
        val current = Circles.intents(log.policy(circle))[id] ?: "none"
        pickOne(cw.intent(id).orEmpty(), options.map { cw.precision(it).orEmpty() }, options.indexOf(current)) { k ->
          val next = LinkedHashMap(Circles.intents(log.policy(circle)))
          next[id] = options[k]
          savePolicy(intents = next)
        }
      }
      R.id.btn_suslikCircleContour -> (payload(item) as? JSONObject)?.takeIf { !it.optBoolean("never_out") }?.let { c ->
        val now = Circles.contours(log.policy(circle)).toMutableList()
        val id = c.optString("id")
        // granted only under its signed name; taken away whatever it is called
        if (id in now) now.remove(id) else if (contourSigned(id)) now.add(id)
        else return UI.showToast(w("name.unsigned") ?: cw.get("card.unverified_name").orEmpty(), Toast.LENGTH_LONG)
        savePolicy(contours = now)
      }
      R.id.btn_suslikCirclePreset -> (payload(item) as? JSONObject)?.optJSONObject("policy")?.let { p ->
        val intents = LinkedHashMap<String, String>()
        p.optJSONObject("intents")?.let { o -> o.keys().forEach { k -> intents[k] = o.optString(k) } }
        val cs = p.optJSONArray("contours")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
        savePolicy(intents, cs, (p.opt("trip_lead_days") as? Number)?.toLong(), p.opt("quotes_auto") as? Boolean, SusCirclesStore.Read.SHEET)
      }
      R.id.btn_suslikCircleMembers -> {
        // a person is in one circle only: one who is in another is named here, and moves on their own page
        val elsewhere = Save.elsewhere(log, circle)
        val people = log.people().filter { it !in elsewhere }
        val names = people.map { personName(it) }
        val group = R.id.btn_suslikContourPick
        val ticked = log.members(circle)
        val items = names.mapIndexed { i, n -> ListItem(ListItem.TYPE_CHECKBOX_OPTION, i + 1, 0, n, i + 1, people[i] in ticked) }
        val b = org.thunderdog.challegram.navigation.SettingsWrapBuilder(group).addHeaderItem((listOf(w("members").orEmpty()) +
            elsewhere.mapNotNull { (p, c) -> said("circle.elsewhere", "person" to personName(p), "circle" to circleName(c).orEmpty()) }).joinToString("\n\n")).setRawItems(items)
          .setAllowResize(items.size > 8).setIntDelegate { _, result ->
            val chosen = people.filterIndexed { i, _ -> result.get(i + 1) == i + 1 }
            save(w("save") ?: "", Save.members(log, circle, chosen))
          }
        w("save")?.let { b.setSaveStr(it) }
        w("cancel")?.let { b.setCancelStr(it) }
        showSettings(b)
      }
      R.id.btn_suslikCircleMember -> (payload(item) as? String)?.let { navigateTo(SusAskerController(context(), tdlib, it)) }
      R.id.btn_suslikCircleAuto -> navigateTo(SusCircleAutoController(context(), tdlib, circle))
      R.id.btn_suslikCircleDelete -> confirm(circleName(circle).orEmpty(), w("delete") ?: return, R.drawable.baseline_delete_24) {
        save(w("delete") ?: "", Save.deleteCircle(log, circle)) { navigateBack() }
      }
    }
  }

  override fun load() {
    loadWithLog(Circles.TRUST_CIRCLES) {}
    loadContours()
  }
}

/**
 * Phase 3: "Answer automatically" for one circle (§7.2, §19): a switch per kind of question, off by default, only for
 * template intents (quote intents can never be switched on). Beside each, the server's line with the recommendation
 * ("≥ 20 unedited sends in a row", never a lock), and above them the server's explanation of what an automatic answer
 * tells the asker. Switching off also goes on the direct path.
 */
// feature: circles.edit
class SusCircleAutoController(context: Context, tdlib: Tdlib, private val circle: String) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCircleAuto

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    banners()
    text(a.optString("explainer"))
    val rows = a.optJSONArray("rows") ?: return@buildList
    addCard((0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.flatMap { r ->
      val allowed = r.optBoolean("allowed")
      listOf(toggle(R.id.btn_suslikCircleAutoRow, R.drawable.baseline_flash_auto_24, cw.intent(r.optString("intent")).orEmpty(),
        Toggle(r.optBoolean("on"), if (!allowed) SusMemoryRows.GREY else if (r.optBoolean("recommended")) SusMemoryRows.GREEN else SusMemoryRows.AMBER, r)),
        row(R.id.btn_suslikCircleAutoLine, R.drawable.baseline_info_24, line(r, "line").orEmpty(), if (r.optBoolean("recommended")) w("autoRecommended") else null, SusMemoryRows.GREY))
    })
    text(line(a, "text"))
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikCircleAutoRow) return
    val r = payload(v.tag as? ListItem) as? JSONObject ?: return
    if (!r.optBoolean("allowed")) return
    val log = SusCirclesStore.log(context()) ?: return
    val on = !r.optBoolean("on")
    save(w("save") ?: "", Save.auto(log, circle, r.optString("intent"), on))
  }

  override fun load() = loadWithLog(Circles.TRUST_CIRCLES + "/" + circle + "/auto") {}
}
