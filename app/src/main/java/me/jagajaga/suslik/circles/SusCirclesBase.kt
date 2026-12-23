/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Contours
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.CircleWords
import me.jagajaga.suslik.core.circles.ContourNames
import me.jagajaga.suslik.core.circles.Outbox
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.Readers
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.core.circles.SignedAnswers
import me.jagajaga.suslik.core.circles.Signing
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusTextBlock
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * What every circles screen shares (Asks, Settings ▸ Circles, a circle, People who can ask, a person, the genesis):
 * its words are the answer's `words` (a key the server does not send leaves its control out), except the app-local
 * words of spec §15.2 ([cw], from words.json); names come from the device's own verified log, never from an answer; it
 * draws the phone's copy first and asks the server behind it; its rows are the Memory page's ([SusMemoryRows]) and the
 * app's action chips ([SusChipsView]), with no styling of its own. What it signs is made by core [Signing] only
 * ([signed]): the lines he reads come from the change itself, and one without its lines is not signed.
 */
// feature: asks.list, circles.edit, askers.list
abstract class SusCirclesBase(context: Context, tdlib: Tdlib) : SusList(context, tdlib), SusCirclesStore.Listener {
  override val pageLoads: Boolean get() = true

  /** The answer on screen. */
  protected var answer: JSONObject? = null
    set(v) {
      field = v
      SusCirclesStore.keepWords(context(), v)
    }

  /** The app-local words (§15.2). */
  protected val cw: CircleWords get() = SusCirclesStore.words

  /** A key's text from the answer's `words`, with its {placeholders} filled from [args]; null leaves the control out. */
  protected fun w(key: String, vararg args: Pair<String, String>): String? {
    return Circles.filled(template(key), *fill(args))
  }

  /** [w], else the word kept here: for what only this app knows of (a write that waits, a text of his it keeps). */
  protected fun said(key: String, vararg args: Pair<String, String>): String? = w(key, *args) ?: cw.said(key, *fill(args))

  /** A word with {n} in the form [n] takes in his language ([CircleWords.counted]), its other placeholders filled from [args]. */
  protected fun counted(key: String, n: Long, vararg args: Pair<String, String>): String? = cw.counted(key, n)?.let { Circles.filled(it, *fill(args)) }

  /** A word as the server sent it, {placeholders} and all: only for what fills it itself ([Circles.deviceRow]). */
  protected fun template(key: String): String? = answer?.optJSONObject("words")?.optString(key)?.takeIf { it.isNotBlank() }

  /** The server's own line in [o] ([key]: line, text, empty), filled from [args]; null when there is none or a hole is left in it. */
  protected fun line(o: JSONObject?, key: String, vararg args: Pair<String, String>): String? =
    (o?.opt(key) as? String)?.let { Circles.filled(it, *fill(args)) }

  private fun fill(args: Array<out Pair<String, String>>): Array<String> = args.flatMap { listOf(it.first, it.second) }.toTypedArray()

  /** A counted word ("<key>#<form>", the form by [me.jagajaga.suslik.core.circles.Plural]) with {n} and [args] filled. */
  protected fun wn(key: String, n: Number, vararg args: Pair<String, String>): String? {
    return Circles.filled(me.jagajaga.suslik.core.circles.Plural.word(answer?.optJSONObject("words"), key, n.toLong()), *fill(args))
  }

  /** A person's first name, as a card speaks of them ("Dana asks", "Tell Dana no"): [personName]'s first word. */
  protected fun firstName(name: String): String = me.jagajaga.suslik.core.circles.CircleWords.firstName(name)

  /** When something came, as a card's head says it: "12 min ago" (design 07). */
  protected fun ago(ms: Long): String? = cw.ago(ms, System.currentTimeMillis())

  /** A name from the verified log, else the app-local "Unverified". */
  protected fun personName(id: String?): String = id?.let { SusCirclesStore.log(context())?.personName(it) } ?: cw.get("card.unverified_name").orEmpty()

  protected fun circleName(id: String?): String? = id?.let { SusCirclesStore.log(context())?.circleName(it) ?: cw.get("card.unverified_name") }

  /** The server's own name for a contour of an answer ([unsigned_name], never signed); null when it has none. */
  protected fun contourHint(c: JSONObject): String? = (c.opt("unsigned_name") as? String ?: c.opt("name") as? String)?.takeIf { it.isNotEmpty() }

  /** The server's own name for a part ([contourHint]) from an answer's contours, for one he has not named yet. */
  protected fun contourHint(a: JSONObject?, id: String): String? {
    val cs = a?.optJSONArray("contours") ?: return null
    return (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }.firstOrNull { it.optString("id") == id }?.let { contourHint(it) }
  }

  /** A contour's signed name from the verified log, else [hint] (the server's own) marked "Unverified". */
  protected fun contourName(id: String, hint: String?): String =
    runCatching { SusCirclesStore.signing(context(), answer).contourHints(mapOf(id to hint.orEmpty())).contourLabel(id) }.getOrNull() ?: cw.get("card.unverified_name").orEmpty()

  protected fun contourSigned(id: String): Boolean = runCatching { SusCirclesStore.signing(context(), answer).contourSigned(id) }.getOrDefault(false)

  protected abstract fun load()

  /** The answer's own sentence (a note), or a red one. */
  protected fun MutableList<ListItem>.text(s: String?, warning: Boolean = false) {
    if (!s.isNullOrBlank()) addNote(s, if (warning) ColorId.textNegative else 0)
  }

  /** False once this device was removed, and while it is suspended (a recovery is removing it): no approve action is offered. */
  protected fun mayApprove(): Boolean = !SusCirclesStore.suspended(context()) && !SusCirclesStore.removed(context())

  /** The approver banner and the head-behind alarm, app-local, above everything else. */
  protected fun MutableList<ListItem>.banners() {
    SusCirclesStore.alarm()?.let { (title, text) -> addNote("$title. $text", ColorId.textNegative) }
    for (p in SusCirclesStore.readers) Readers.line(p, cw)?.let { addNote(it, ColorId.textNegative) }
    SusCirclesStore.banner(context(), answer?.optJSONObject("words"))?.let { addNote(it, 0) }
    if (SusCirclesStore.keyMissing(context())) (w("audit_key.missing") ?: SusCirclesStore.word(context(), "audit_key.missing"))?.let { addNote(it, ColorId.textNegative) }
    // an approver change an older version had queued was dropped: say it was not sent, once, in the answer's words
    if (answer != null && SusCirclesStore.takeDroppedApprover(context()) > 0)
      listOfNotNull(w("result.refused"), w("needsServer")).joinToString("\n").takeIf { it.isNotEmpty() }?.let { UI.showToast(it, Toast.LENGTH_LONG) }
    stopped()
    narrowings()
  }

  /**
   * Pause all answers (stop.all) holds: said on top as text, with the one button that ends it (Resume answers), which is
   * not there while the stop itself is still on its way.
   */
  private fun MutableList<ListItem>.stopped() {
    if (!SusCirclesStore.stopHolds(context())) return
    val lift = w("liftStop")?.takeIf { mayApprove() && SusCirclesStore.outbox(context())?.stopping() != true }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      // text and its chip alone, no icon: both start at the card's inset
      textBlock(R.id.btn_suslikCirclesStopped, null, said("stop.on").orEmpty(), said("stop.detail"), wide = true),
      lift?.let { chipsRow(R.id.btn_suslikCirclesStoppedChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_play_circle_filled_24_white, it, primary = true) to { liftStops(it) }), wide = true)) },
    ))
  }

  /** Resume answers from a page's own row (Circles settings): the same as the button on top. */
  protected fun resumeAnswers() {
    w("liftStop")?.takeIf { mayApprove() && SusCirclesStore.outbox(context())?.stopping() != true }?.let { liftStops(it) }
  }

  /** Every stop at once, now or not at all: a lift that waited would let answers out when he no longer expects it. */
  private fun liftStops(title: String) {
    val log = SusCirclesStore.log(context()) ?: return
    val direct = SusCirclesStore.outbox(context())?.pageStops().orEmpty()
    save(title, Save.liftStops(log, direct) ?: return load(), needsServer = true, beside = Signing.Beside().stops(direct))
  }

  // ---------------------------------------------------------------- the contours' names that wait for his signature

  /**
   * Trips and quotes come only from a contour whose name he signed, and a server that does not take those names yet sends
   * no words for them: then nothing that needs a contour is offered, no trip and no preset that has one either.
   */
  protected fun takesNames(): Boolean = w("contour.name.confirm") != null

  private var contourPage: Contours.Page? = null
  private var contoursWanted = false

  /** Memory's contours, for one that is in no signed list yet: asked quietly, and without them only the signed ones are offered. */
  protected fun loadContours() {
    contoursWanted = true   // before the log is read this device is no approver yet: asked again once it came
    if (!mayConfirmNames()) return
    me.jagajaga.suslik.cache.SusGet.get(this, null, Contours.PATH, false, { text, _ ->
      if (!isDestroyed) {
        contourPage = runCatching { Contours.parsePage(text) }.getOrNull()
        rebuild()
      }
    }) { }
  }

  /** The names that wait for his signature, for a Save that signs some of them ([listed]: the trust circles' `contours`). */
  protected fun contourNames(listed: org.json.JSONArray?): ContourNames? {
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return null
    if (listed == null || !mayConfirmNames()) return null
    return ContourNames(log, listed, contourPage?.takeIf { it.state == Contours.State.READY }?.contours, ContourNames.going(SusCirclesStore.outbox(context())?.held().orEmpty()))
  }

  private fun mayConfirmNames() = mayApprove() && SusCirclesStore.deviceState(context()) == me.jagajaga.suslik.core.circles.CircleLog.DeviceState.APPROVER

  /**
   * A circle takes a contour only under a name he signed, so the names that wait are confirmed here: each as it will
   * read, the one it takes the place of, and one save for all of them. [listed]: the trust circles' `contours`. Nothing
   * without every word of it (a server that does not take the names yet).
   */
  protected fun MutableList<ListItem>.contourNames(listed: org.json.JSONArray?) {
    if (listed == null || !mayConfirmNames()) return
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return
    val says = w("contour.name.text") ?: return
    val unsigned = w("contour.name.unsigned") ?: return
    val one = w("contour.name.confirm") ?: return
    val all = w("contour.name.confirmAll") ?: return
    val names = ContourNames(log, listed, contourPage?.takeIf { it.state == Contours.State.READY }?.contours, ContourNames.going(SusCirclesStore.outbox(context())?.held().orEmpty()))
    if (names.waiting.isEmpty()) return
    if (foundParts(names, unsigned)) return
    val single = names.waiting.size == 1
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(names.waiting.flatMap { n ->
      val lock = n.neverOut() || (0 until listed.length()).any { i -> listed.optJSONObject(i)?.let { it.optString("id") == n.id && it.optBoolean("never_out") } == true }
      listOfNotNull(
        row(R.id.btn_suslikContourName, if (lock) R.drawable.baseline_lock_24 else R.drawable.baseline_label_24, n.name,
          n.signed?.let { w("contour.name.renamed", "name" to n.name, "old" to it) } ?: unsigned, SusMemoryRows.AMBER),
        // a contour that joins the list is signed with it, so then every name goes in one save
        if (single || names.addsToList()) null
        else chipsRow(R.id.btn_suslikContourNameChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_check_24, one) to { confirmNames(one, names, listOf(n)) }))),
      )
    } + (if (single) one else all).let { label ->
      chipsRow(R.id.btn_suslikContourNameChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_check_24, label) to { confirmNames(label, names, names.waiting) })))
    })
    text(says)
  }

  /**
   * The parts Suslik found (the parts job's, each with its kind) as one line, "Suslik found 23 parts of your data", with one
   * Confirm for every name that waits: one fingerprint signs their names, the kinds the parts job gave them and the list
   * that adds them (the owner: "no-one will label anything, do that automatically"). The signing sheet lists each name
   * and kind. Any other name that waits is said under it, in the same save. False (the per-name card instead) when
   * Suslik found none, or the server has not the words.
   */
  private fun MutableList<ListItem>.foundParts(names: ContourNames, unsigned: String): Boolean {
    val found = names.found().takeIf { it > 0 } ?: return false
    val title = wn("contour.new", found) ?: return false
    val text = w("contour.new.text") ?: return false
    val confirm = w("confirm") ?: return false
    // the other names that wait (a part renamed in Memory, one he added there) go in the same save: each said under
    // the text, as its own row would say it, so the one Confirm signs nothing he was not shown
    val renamed = names.waiting.filter { it.kind == null }.map { n -> n.signed?.let { w("contour.name.renamed", "name" to n.name, "old" to it) } ?: "${n.name}: $unsigned" }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    // text, not a tile row (nothing to tap but its one button), as "Pause all answers" says it on top
    addCard(listOf(
      textBlock(R.id.btn_suslikContourFound, null, title, (listOf(text) + renamed).joinToString("\n"), wide = true, style = SusTextBlock.Style.HEADING),
      chipsRow(R.id.btn_suslikContourNameChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_check_24, confirm, primary = true) to { confirmNames(confirm, names, names.waiting) }), wide = true)),
    ))
    return true
  }

  private fun confirmNames(title: String, names: ContourNames, chosen: List<ContourNames.Waiting>) {
    val log = SusCirclesStore.log(context()) ?: return
    val save = names.save(chosen)
    val a = try {
      SusCirclesStore.contourSigning(context(), answer, contourPage).change(ContourNames.OP, save.leaves, save.extra(), null)
    } catch (e: RuntimeException) {
      return SusCirclesStore.sayRefused(context(), e)
    }
    SusCirclesStore.signed(this, tdlib, title, answer?.optString("title").orEmpty(), a, save.method, save.path, save.about, SusCirclesStore.Read.FITS, false,
      { e -> refusedWrite(e) }, {}) {
      save.texts.forEach { (hash, text) -> log.putContent(hash, text) }
      if (!isDestroyed) load()
    }
  }

  private var showsNarrowings = false

  /**
   * What was switched off and who has it (§8.2): each narrowing on its way, "not sent yet" until the server or the asker
   * page confirms it, then which of them did; and, while this device does not know the asker page's address, that only
   * the server was asked. One the server refused stays until he has read it (Done). With them what else he signed and is
   * not going through, each with Discard, and what is not sent any more.
   */
  private fun MutableList<ListItem>.narrowings() {
    showsNarrowings = true
    val box = SusCirclesStore.outbox(context()) ?: return
    val list = box.rows(SusCirclesStore.log(context()))
    // a decision that waited out its 24 hours, or what he took back when it may have reached the server already
    val ended = box.ended().mapNotNull { e ->
      val why = said(if (e.expired) "queue.expired" else "queue.taken_back")
      why?.let { row(R.id.btn_suslikCirclesNarrow, R.drawable.baseline_error_24, oneLine(e.shown), it, if (e.expired) SusMemoryRows.RED else SusMemoryRows.AMBER) }
    }
    val held = box.held().flatMap { write ->
      listOfNotNull(
        row(R.id.btn_suslikCirclesNarrow, R.drawable.baseline_schedule_24, oneLine(write.shown), said(if (box.failing(write)) "write.stuck" else "narrow.waiting"), if (box.failing(write)) SusMemoryRows.RED else SusMemoryRows.AMBER),
        said("queue.discard")?.let { chipsRow(R.id.btn_suslikCirclesNarrowChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_delete_24, it) to { discard(box, write) }))) },
      )
    }
    if (list.isEmpty() && ended.isEmpty() && held.isEmpty()) return
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(ended + held + list.flatMap { n ->
      val refused = n.serverRefused()
      val has = listOfNotNull(
        w("narrow.server").takeIf { n.server() == Outbox.Way.CONFIRMED },
        (w("narrow.server_refused").takeIf { refused } ?: w("narrow.page")).takeIf { n.page() == Outbox.Way.CONFIRMED },
        (w("narrow.waiting") ?: w("willSendOnline")).takeIf { n.notSentYet() },
        // both ways refused it: it is not in force anywhere
        w("result.refused").takeIf { n.server() != Outbox.Way.CONFIRMED && n.page() != Outbox.Way.CONFIRMED && !n.notSentYet() },
        w("narrow.no_page").takeIf { box.noHost() && n.page() == Outbox.Way.WAITING },
      )
      val somewhere = n.server() == Outbox.Way.CONFIRMED || n.page() == Outbox.Way.CONFIRMED
      val (icon, tile) = when {
        refused && somewhere -> R.drawable.baseline_warning_24 to SusMemoryRows.AMBER
        somewhere -> R.drawable.baseline_check_24 to SusMemoryRows.GREEN
        n.notSentYet() -> R.drawable.baseline_schedule_24 to SusMemoryRows.AMBER
        else -> R.drawable.baseline_error_24 to SusMemoryRows.RED
      }
      // a stop in force somewhere reads as one, not as the button that makes it
      val title = if (n.stop() == null) null else if (somewhere) said("stop.on") else w("stopAll")
      listOfNotNull(
        row(R.id.btn_suslikCirclesNarrow, icon, title ?: oneLine(n.shown), has.joinToString("\n").ifEmpty { null }, tile),
        if (refused) w("done")?.let { chipsRow(R.id.btn_suslikCirclesNarrowChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_check_24, it) to { box.dismiss(n) }))) } else null,
      )
    })
  }

  /** The lines he signed, as a row's title. */
  private fun oneLine(shown: String) = shown.replace("\n", " · ")

  /** Not sent any more: a digest question it answered may be asked again, and the page shows what it was about as it was. */
  private fun discard(box: Outbox, write: Circles.Write) {
    if (box.discard(write)) SusCirclesStore.askAgain(context(), write)
    load()
  }

  /**
   * A row: the title over its lines (the Memory page's row); with no lines, the plain setting row whose title wraps,
   * so a text alone sits in a row of its own height instead of one that keeps room for lines it does not have.
   */
  protected fun row(id: Int, icon: Int, title: String, lines: String? = null, tile: Int = SusMemoryRows.BLUE, payload: Any? = null, negative: Boolean = false): ListItem =
    if (lines.isNullOrEmpty()) ListItem(ListItem.TYPE_SETTING, id, icon, title, false).setData(Tile(tile, payload))
      .apply { if (negative) setTextColorId(org.thunderdog.challegram.theme.ColorId.textNegative) }
    else SusMemoryRows.row(id, icon, SusMemoryRows.Info(title, lines, tile, negative = negative, payload = payload))

  /**
   * A tappable one-line row (Telegram X's setting row with the tile). Not [enabled] (Continue before its tick, Save
   * before there is anything to save), it is plainly off: the same icon and text, both in the dimmed text colour, on a
   * dimmed grey tile, in the same place (never an empty tile).
   */
  protected fun button(id: Int, icon: Int, label: String, tile: Int = SusMemoryRows.BLUE, payload: Any? = null, enabled: Boolean = true): ListItem =
    ListItem(ListItem.TYPE_SETTING, id, icon, label, false).setData(if (enabled) Tile(tile, payload) else Tile(OFF_TILE, payload, off = true))

  /** A setting row's tile and payload; [off]: an off [button], drawn at [OFF_TEXT_ALPHA] and not tappable. */
  protected class Tile(val tile: Int, val payload: Any?, val off: Boolean = false)

  protected fun payload(item: ListItem?): Any? = when (val d = item?.data) {
    is Tile -> d.payload
    is SusMemoryRows.Info -> d.payload
    is Toggle -> d.payload
    is Check -> d.payload
    is Text -> d.payload
    else -> null
  }

  /**
   * A card's answer as text blocks, each under its label: what the asker will see ("Dana will see this"), then the same
   * answer in his own language when it differs ("In your language": the preview is no translation, §15). None without a body.
   */
  protected fun answerRows(c: me.jagajaga.suslik.core.circles.AskCard, person: String, payload: Any? = null): List<ListItem> =
    if (c.hasBody()) textRows(c.bodyText(), c.preview(), person, payload) else emptyList()

  /** The same for an answer he signed: what goes out, whatever the draft says. */
  protected fun answerRows(a: SignedAnswers.Answer, person: String, payload: Any? = null): List<ListItem> = textRows(a.text, a.preview, person, payload)

  private fun textRows(text: String, preview: String?, person: String, payload: Any?): List<ListItem> {
    val rows = ArrayList<ListItem>()
    rows += textBlock(R.id.btn_suslikAsksBody, w("askerWillSee", "person" to person), text, payload = payload)
    preview?.takeIf { it.isNotBlank() && it != text }?.let {
      rows += textBlock(R.id.btn_suslikAsksBody, w("label.inYourLanguage"), it, payload = payload)
    }
    return rows
  }

  /** The days the day signer's statement warns about, in red above the buttons: it is sent alone, with his eyes on it. */
  protected fun warningRow(c: me.jagajaga.suslik.core.circles.AskCard, person: String): ListItem? = c.warnedDays(System.currentTimeMillis())?.let { days ->
    note(R.id.btn_suslikAsksRisk, Signing.warning(cw, c, person, days), SusTextBlock.Tone.BAD)
  }

  /** A note in a card: the text block's quieter line alone (a reason, a warning in [tone]), nothing to tap. */
  protected fun note(id: Int, text: String, tone: SusTextBlock.Tone = SusTextBlock.Tone.PLAIN, payload: Any? = null, wide: Boolean = false): ListItem =
    textBlock(id, null, "", text, noteTone = tone, payload = payload, wide = wide)

  /**
   * Every asked part [c]'s own text leaves out, or [signed] when he signed less of it, and why: one row for each kind of
   * question, a line for each of its days ([CircleWords.leftOut]). What Send signs says it too.
   */
  protected fun leftOutRows(c: me.jagajaga.suslik.core.circles.AskCard, signed: SignedAnswers.Answer? = null): List<ListItem> =
    cw.leftOut(c.parts().filter { if (signed == null) it["status"] != "draft" else signed.leftOut.contains(it["n"] as? Long) }, c.readyCode == "hold", personName(c.person())).map { (title, lines) ->
      note(R.id.btn_suslikAsksPart, listOfNotNull(title, lines).joinToString("\n"))
    }

  /** A switch row. */
  protected class Toggle(val on: Boolean, val tile: Int, val payload: Any? = null)

  /** A [check] row: [count] at its end; [opens]: a chevron after it; [off]: dimmed and not tappable. */
  protected class Check(val count: String?, val opens: Boolean, val off: Boolean, val payload: Any?)

  /**
   * A tick box row, the box at its start (a topic, a fact): the label wraps, never cut. [opens]: the box is its own
   * target (the row's first [CHECK_COLUMN_DP], at least 48 dp), a tap on it is [toggled], a tap on the rest of the row is
   * the page's onClick and opens what the row names (the chevron says so); otherwise the whole row is the page's onClick.
   */
  protected fun check(id: Int, label: String, on: Boolean, count: String? = null, opens: Boolean = false, off: Boolean = false, payload: Any? = null): ListItem =
    ListItem(ListItem.TYPE_CHECKBOX_OPTION_REVERSE, id, 0, label, on).setData(Check(count, opens, off, payload))

  /** A [check] row's box tapped, on a row that [Check.opens]. */
  protected open fun toggled(item: ListItem) {}

  /** A counted word with its number grouped as the phone's language groups it ("272,695 facts"). */
  protected fun grouped(key: String, n: Long): String? =
    cw.counted(key, n)?.replaceFirst(n.toString(), java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag(cw.lang)).format(n))

  protected fun toggle(id: Int, icon: Int, label: String, t: Toggle): ListItem = ListItem(ListItem.TYPE_RADIO_SETTING, id, icon, label, false).setData(t)

  /**
   * A tick box row (Telegram X's checkbox option, the box at the row's end): his own word that he did something only
   * he can do ("I saved it somewhere safe"). The whole row ticks it; the page keeps [on] and draws the row again.
   */
  protected fun tick(id: Int, label: String, on: Boolean): ListItem = ListItem(ListItem.TYPE_CHECKBOX_OPTION_MULTILINE, id, 0, label, on)

  /**
   * The fixed "someone else's words" component (§15.1): an asker's question, shown literally but with control, format
   * and private-use characters stripped and its lines capped, so nobody else's text can pose as the app's; a machine
   * translation sits under it, labelled as such. Text, not a row: nothing about it is tappable.
   */
  protected fun foreign(id: Int, asker: String, text: String, translation: String?, payload: Any? = null, asked: Boolean = false): ListItem {
    val shown = me.jagajaga.suslik.core.circles.AskText.foreign(text)
    // a translation is never shown unlabelled: without the word it stays out
    val lines = translation?.let { t -> w("label.machineTranslation")?.let { it + ": " + me.jagajaga.suslik.core.circles.AskText.foreign(t) } }
    // whose words they are ("Dana asks", design 07: the first name; "Ana asked" on a card he declined, 07b), and the
    // quote mark beside them: never the app speaking
    return textBlock(id, said(if (asked) "card.asked" else "card.asks", "person" to firstName(asker)), shown, lines, payload = payload, quoted = true)
  }

  // ---------------------------------------------------------------- what the drafter wrote (suslik#245)

  /**
   * Where a suggestion's facts come from, in desk-core's words (design 07): "Suslik wrote this from your calendar",
   * "…from your whereabouts", "…from your calendar, as free/busy", two joined by suggestion.from.and
   * ([AskCard.suggestionFrom]), or "Suslik wrote this" when it tells none.
   */
  protected fun suggestionFrom(c: me.jagajaga.suslik.core.circles.AskCard): String? {
    val from = suggestionSources(c)
    if (from.isEmpty()) return said("suggestion.from.nothing")
    val joined = from.reduceRight { a, b -> said("suggestion.from.and", "a" to a, "b" to b) ?: a }
    return said("suggestion.from", "from" to joined)
  }

  /** Each data part a suggestion tells ("your calendar", "your whereabouts", "your own words"). */
  protected fun suggestionSources(c: me.jagajaga.suslik.core.circles.AskCard): List<String> = c.suggestionFrom().mapNotNull { p ->
    val days = if (p[1] != null) cw.days(p[1], p[2]) else null
    said("suggestion.from." + p[0], "dates" to days.orEmpty())?.trim()
  }

  /** What a suggestion did not have: the data parts this circle does not share, a line each. */
  protected fun suggestionMissing(s: me.jagajaga.suslik.core.circles.AskCard.Suggestion): List<String> = s.missing.mapNotNull { said("suggestion.missing.$it") }

  /** Why there is no suggestion to show (still being written, or the reason it failed); null for a ready one or none. */
  protected fun suggestionState(s: me.jagajaga.suslik.core.circles.AskCard.Suggestion?): String? = when (s?.state) {
    "drafting" -> said("suggestion.drafting")
    "failed" -> said("suggestion.failed." + s.why) ?: said("suggestion.failed.model")
    else -> null
  }

  /**
   * A ready suggestion as text blocks: what Suslik wrote, under where it came from (in the accent), with what the circle
   * does not share under it; then the same reply in his own language when it is written in the asker's.
   */
  protected fun suggestionRows(c: me.jagajaga.suslik.core.circles.AskCard, payload: Any? = null): List<ListItem> {
    val s = c.suggestion()?.takeIf { it.isReady() } ?: return emptyList()
    val notes = ArrayList<String>()
    // written in his language for an asker in another: the asker's could not be checked
    if (s.lang != (c.askObj()["lang"] as? String) && s.preview == null) said("suggestion.otherLang")?.let { notes += it }
    notes += suggestionMissing(s)
    // "Suslik's answer" (the owner's reset: it is written from the facts his circles tick), else where it came from
    val rows = arrayListOf(textBlock(R.id.btn_suslikAsksBody, said("suggestion.answer") ?: suggestionFrom(c), s.text, notes.joinToString("\n").ifEmpty { null },
      labelTone = SusTextBlock.Tone.GOOD, payload = payload))
    s.preview?.takeIf { it.isNotBlank() && it != s.text }?.let { rows += textBlock(R.id.btn_suslikAsksBody, said("suggestion.preview"), it, payload = payload) }
    // "From 3 facts": the facts it was written from, a tap away
    if (s.quotes.isNotEmpty()) counted("suggestion.quotes", s.quotes.size.toLong())?.let { rows += row(R.id.btn_suslikAsksQuotes, R.drawable.baseline_format_quote_close_24, it, null, SusMemoryRows.BLUE, c) }
    return rows
  }

  // ---------------------------------------------------------------- trips Suslik found (suslik#247)

  /** A trip the settings answer lists that Suslik found itself (`tf_`, no content of his): only ever said not right. */
  protected fun isFoundTrip(t: JSONObject): Boolean = Circles.foundTrip(t.optString("id")) && t.isNull("sha")

  /** Where and when a found trip is, as he reads it ("Varmond", "21–27 Dec": the app's short days); null when it does not say. */
  protected fun foundTripPlace(t: JSONObject): Pair<String, String>? {
    val place = Signing.foundPlace(cw, t.optString("country"), t.optString("city").takeIf { !t.isNull("city") }) ?: return null
    val days = cw.span(t.optString("from"), t.optString("to"), SusCirclesStore.today()) ?: return null
    // the days on one line: a narrow screen broke "9–13 Jan" after its dash (word joiners hold the range together)
    return place to days.replace("–", "\u2060–\u2060")
  }

  /** Where a found trip was found, only as its row's `sources` say ([Circles.foundTripSource]); null when it does not say. */
  protected fun foundTripSource(t: JSONObject): String? =
    Circles.foundTripSource(t.optJSONArray("sources")?.let { a -> (0 until a.length()).map { a.optString(it) } })

  /** "Not right?": his word on a found trip's days, so no circle is told of it ([Save.notRight]); the sheet names the city the card did. */
  protected fun notRight(t: JSONObject) {
    val log = SusCirclesStore.log(context()) ?: return
    val s = try { Save.notRight(log, t.optString("id"), t.optString("from"), t.optString("to"), t.optString("country")) } catch (e: RuntimeException) {
      return SusCirclesStore.sayRefused(context(), e)
    }
    save(said("found.notRight").orEmpty(), s, beside = Signing.Beside().foundTrip(t.optString("id"), t.optString("city").takeIf { !t.isNull("city") }))
  }

  /**
   * Static text in a card ([SusTextBlock]): a grey [label] over the [text], a quieter [note] under it, at the card's text
   * column, with nothing to tap. The only way a circles screen shows text that does nothing: a tile row reads as a
   * button, so it is only ever drawn for an action (design rule R2; the guard tileRowsActAndTextIsAText). [step] makes
   * it a numbered step; [wide] a card with no icon column, [style] a heading or a code ([SusTextBlock.Style]).
   */
  protected fun textBlock(id: Int, label: String?, text: String, note: String? = null, labelTone: SusTextBlock.Tone = SusTextBlock.Tone.PLAIN,
                          noteTone: SusTextBlock.Tone = SusTextBlock.Tone.PLAIN, step: SusTextBlock.Step? = null, number: Int = 0, payload: Any? = null,
                          quoted: Boolean = false, wide: Boolean = false, style: SusTextBlock.Style = SusTextBlock.Style.PLAIN, icon: Int = 0): ListItem =
    ListItem(ROW_TEXT, id).setData(Text(SusTextBlock.Block(label, text, note, labelTone, noteTone, step, number, quoted, wide, style, icon), payload))

  protected class Text(val block: SusTextBlock.Block, val payload: Any?)

  // ---------------------------------------------------------------- the chips under a card

  /**
   * [wide]: the chips of a card with no icon column, whose links start at its inset as its text does ([SusTextBlock.Block.wide]).
   * [columns]: equal cells side by side ([SusChipsView.columns]: the numbers to choose from on "Confirm it's {person}"), or 0.
   */
  protected class Chips(val chips: List<Pair<SusChipsView.Chip, () -> Unit>>, val wide: Boolean = false, val columns: Int = 0)

  protected fun chipsRow(id: Int, chips: Chips): ListItem = ListItem(ROW_CHIPS, id).setData(chips)

  /** A card of this screen: the chips stand right under what they act on, and text under the row it is about, with no line between. */
  private val chevron by lazy { org.thunderdog.challegram.util.EndIconModifier(R.drawable.round_keyboard_arrow_right_24, ColorId.icon) }

  protected fun MutableList<ListItem>.addCard(rows: List<ListItem>) {
    val from = size
    addCard(rows) { it.viewType == ROW_CHIPS || it.viewType == ROW_TEXT }
    // a tick box row has no icon column: the line above it runs the card's width, as over Telegram X's own tick lists
    for (i in from + 1 until size) if (this[i - 1].viewType == ListItem.TYPE_SEPARATOR && this[i].viewType == ListItem.TYPE_CHECKBOX_OPTION_REVERSE) this[i - 1] = ListItem(ListItem.TYPE_SEPARATOR_FULL)
  }

  /** A QR code row: the code drawn from [text] (an invite link, a device key, the pins), on the card's filling. */
  protected fun qrRow(id: Int, text: String): ListItem = ListItem(ROW_QR, id).setData(QrText(text))

  protected class QrText(val text: String)

  /**
   * The Copy chip, under a code or number shown to write down, compare or pass on (design 05): one chip in its own row
   * of the card, the same component and the same action for all of them. [text] goes as it is shown; a [secret] (a
   * recovery code, a device's one-time code) is copied as sensitive and taken off the clipboard a minute later
   * ([SusCodeClip]); [said] is the toast once it is copied.
   */
  protected fun copyRow(text: String, secret: Boolean, said: String? = cw.get("copied")): ListItem? =
    cw.get("copy")?.let { label -> chipsRow(R.id.btn_suslikCirclesCopy, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_content_copy_24, label) to { copy(text, secret, said) }))) }

  /**
   * A code to write down (design 05) in its own card: drawn as [Proto.codeLines] (no group a lone character), with the
   * Copy chip, which copies [code] exactly as the protocol writes it. The recovery code and a device's code are secrets.
   */
  protected fun MutableList<ListItem>.addCodeCard(id: Int, label: String?, code: String, note: String? = null, secret: Boolean = true,
                                                  said: String? = cw.get("copied")) =
    addCard(listOfNotNull(textBlock(id, label, Proto.codeLines(code), note, wide = true, style = SusTextBlock.Style.CODE), copyRow(code, secret, said)))

  /**
   * A new recovery code, as one component wherever one is made (design 05; set-up and Approvers ▸ New recovery code):
   * "Save your recovery code", what it is for, the code card with Copy, what a copy does, any [notes] (devices left
   * out), his tick and Continue. Shown once, never typed back.
   */
  protected fun MutableList<ListItem>.addRecoveryCode(codeId: Int, tickId: Int, continueId: Int, code: String, saved: Boolean, notes: List<String> = emptyList()) {
    said("recovery.title")?.let { addHeader(it) }
    text(said("recovery.text"))
    addCodeCard(codeId, said("recovery.label"), code, said = cw.get("recoveryCopied"))
    text(said("recovery.clipboard"))
    for (n in notes) text(n, true)
    addSavedRows(tickId, continueId, saved)
  }

  /**
   * Under a recovery code (design 05): his own tick, "I saved it somewhere safe", and Continue, off until it is ticked.
   * The code is never typed back; the screen acts on [continueId] only while [saved].
   */
  private fun MutableList<ListItem>.addSavedRows(tickId: Int, continueId: Int, saved: Boolean) {
    said("recovery.saved")?.let { addCard(listOf(tick(tickId, it, saved))) }
    said("recovery.continue")?.let { addCard(listOf(button(continueId, R.drawable.baseline_check_24, it, SusMemoryRows.GREEN, enabled = saved))) }
  }

  /** [copyRow]'s tap. */
  private fun copy(text: String, secret: Boolean, said: String?) {
    if (!SusCodeClip.copy(context(), text, secret)) return
    said?.let { UI.showToast(it, Toast.LENGTH_SHORT) }
  }

  override fun createRow(type: Int): View = if (type == ListItem.TYPE_CUSTOM - ROW_QR) android.widget.ImageView(context()).also {
    val side = org.thunderdog.challegram.tool.Screen.dp(240f)
    it.layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, side + org.thunderdog.challegram.tool.Screen.dp(32f))
    it.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
    it.setPadding(0, org.thunderdog.challegram.tool.Screen.dp(16f), 0, org.thunderdog.challegram.tool.Screen.dp(16f))
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.filling, this)
  } else if (type == ListItem.TYPE_CUSTOM - ROW_TEXT) SusTextBlock(context()).also {
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.filling, this)
    addThemeInvalidateListener(it)
  } else SusChipsView(context()).also {
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.filling, this)
  }

  override fun bindRow(item: ListItem, view: View) {
    (item.data as? QrText)?.let { q ->
      (view as? android.widget.ImageView)?.let { iv ->
        iv.setImageBitmap(SusQr.bitmap(q.text, org.thunderdog.challegram.tool.Screen.dp(240f)))
        iv.contentDescription = "QR"
      }
      return
    }
    (item.data as? Text)?.let { t ->
      val v = view as? SusTextBlock ?: return
      // the card's own inset above its first block and under its last; half the gap between two blocks elsewhere
      val i = adapter.items.indexOf(item)
      val above = adapter.items.getOrNull(i - 1)?.viewType
      v.first = above == ListItem.TYPE_SHADOW_TOP
      v.afterRow = above != null && above != ListItem.TYPE_SHADOW_TOP && above != ROW_TEXT && above != ROW_CHIPS && above != ListItem.TYPE_SEPARATOR
      v.last = adapter.items.getOrNull(i + 1)?.viewType == ListItem.TYPE_SHADOW_BOTTOM
      v.block = t.block
      return
    }
    val v = view as? SusChipsView ?: return
    val c = item.data as? Chips ?: return
    v.chips = c.chips.map { it.first }
    v.columns = c.columns
    v.linkColumn = if (c.wide) SusTextBlock.CARD_INSET else SusTextBlock.TEXT_COLUMN
    v.marked = emptySet()
    v.onChip = { i -> c.chips.getOrNull(i)?.second?.invoke() }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
    // a recycled row is on again unless it is an off button (below)
    view.setDisabledAlpha(-1f)
    view.setEnabled(true)
    if (SusMemoryRows.bind(item, view)) return
    when (item.viewType) {
      ListItem.TYPE_RADIO_SETTING -> {
        val t = item.data as? Toggle ?: return
        view.setSuslikIconTile(t.tile)
        view.toggler.setRadioEnabled(t.on, isUpdate)
        // the server's words may be a sentence ("Urgent: tell me at once, not at the digest"): wrapped, never cut
        view.setAllowMultiLineName(true)
        view.contentDescription = item.string.toString()
      }
      ListItem.TYPE_CHECKBOX_OPTION_REVERSE -> {
        val c = item.data as? Check ?: return
        // a fact is a sentence: wrapped, never cut with "…"
        view.setAllowMultiLineName(true)
        view.setData(c.count)
        view.forcePadding(org.thunderdog.challegram.tool.Screen.dp(CHECK_COLUMN_DP.toFloat()), if (c.opens) org.thunderdog.challegram.tool.Screen.dp(32f) else 0)
        view.setDrawModifier(if (c.opens) chevron else null)
        view.findCheckBox()?.alpha = if (c.off) OFF_TEXT_ALPHA else 1f
        if (c.off) {
          view.setDisabledAlpha(OFF_TEXT_ALPHA)
          view.setEnabled(false)
        }
        // the box's own target, over the row's start: a tap there ticks, the rest of the row opens
        val box = (0 until view.childCount).map { view.getChildAt(it) }.firstOrNull { it.getTag(R.id.btn_suslikCircleTopic) == true } ?: boxTarget(view)
        box.visibility = if (c.opens && !c.off) View.VISIBLE else View.GONE
        box.setOnClickListener { toggled(item) }
        box.contentDescription = item.string.toString()
        box.isSelected = item.isSelected
        view.contentDescription = listOfNotNull(item.string.toString(), c.count).joinToString(", ")
      }
      ListItem.TYPE_SETTING -> {
        val t = item.data as? Tile
        view.setSuslikIconTile(t?.tile ?: SusMemoryRows.BLUE)
        if (t?.off == true) {
          view.setDisabledAlpha(OFF_TEXT_ALPHA)
          view.setEnabled(false)
        }
        view.setAllowMultiLineName(true)
        view.contentDescription = item.string
      }
    }
  }

  /** A [check] row's box target: nothing drawn, the row's first [CHECK_COLUMN_DP] its own tap. */
  private fun boxTarget(row: SettingView): View {
    val b = View(context())
    b.setTag(R.id.btn_suslikCircleTopic, true)
    b.layoutParams = android.widget.FrameLayout.LayoutParams(org.thunderdog.challegram.tool.Screen.dp(CHECK_COLUMN_DP.toFloat()),
      android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.START)
    row.addView(b)
    return b
  }

  // ---------------------------------------------------------------- writes

  /** Offline (or the server out of reach): the answer's `words.needsServer`. */
  protected fun needsServer() {
    UI.showToast(w("needsServer") ?: PlainReason.OFFLINE, Toast.LENGTH_LONG)
  }

  /** A refused write: the server's own sentence, then the page as it is now. */
  protected open fun refusedWrite(e: GatewayError?) {
    if (isDestroyed) return
    when {
      e == null -> SusCirclesStore.banner(context(), answer?.optJSONObject("words"))?.let { UI.showToast(it, Toast.LENGTH_LONG) }
      // nothing changed on the server: no reload, which offline would only add "Couldn't update" under the toast
      Circles.unreachable(e.status, e.message) -> return needsServer()
      // this device approves nothing any more: in his language, never the server's line for a log
      Circles.notApprover(e) -> UI.showToast(SusCirclesStore.notApproverLine(context(), e), Toast.LENGTH_LONG)
      // a refusal desk-core words itself in the owner's language (clock, ts_order, person_has_asker): its own words
      Circles.refusalWords(e) != null -> UI.showToast(Circles.refusalWords(e), Toast.LENGTH_LONG)
      // a clock refusal without words: how far off this device is
      e.code == "clock" && e.serverTime > 0 -> UI.showToast(Circles.clockLine(e.serverTime, System.currentTimeMillis(),
        cw.get("clock.ahead").orEmpty(), cw.get("clock.behind").orEmpty()), Toast.LENGTH_LONG)
      else -> UI.showToast(PlainReason.of(e.status, e.message), Toast.LENGTH_LONG)
    }
    load()
  }

  /**
   * Signs and sends one Save of this screen (one biometric): [make] turns the change into what may be signed and its
   * lines (core [Signing]); what it refuses is not signed, and he is told so. [read] is where he reads the lines;
   * [stopped] runs when nothing was signed or it was refused. See [SusCirclesStore.signed].
   */
  protected fun signed(
    title: String, method: String, path: String, about: String, needsServer: Boolean = false, read: SusCirclesStore.Read = SusCirclesStore.Read.FITS,
    stopped: () -> Unit = {}, remake: SusCirclesStore.Remake? = null, done: (String?) -> Unit = { load() }, make: (Signing) -> Signing.Approved,
  ) {
    val a = try { make(SusCirclesStore.signing(context(), answer)) } catch (e: RuntimeException) {
      stopped()
      return SusCirclesStore.sayRefused(context(), e)
    }
    SusCirclesStore.signed(this, tdlib, title, answer?.optString("title").orEmpty(), a, method, path, about, read, needsServer,
      { e -> if (!isDestroyed) { stopped(); refusedWrite(e) } }, { if (!isDestroyed) stopped() }, remake) { json -> if (!isDestroyed) done(json) }
  }

  // ---------------------------------------------------------------- his own words

  /**
   * His own words (Send of what Suslik wrote, Edit, Add a sentence: PROTOCOL.md §10, `kind: "owner"` or a template with
   * his sentence): the decision is signed and posted at once, as every other send, where he reads it as [read]. Nothing
   * checks the text first: draft-check is gone. [idle]: nothing was signed or it was refused; [sent]: it was posted, or
   * queued while offline.
   */
  protected fun sendOwn(
    card: me.jagajaga.suslik.core.circles.AskCard, send: me.jagajaga.suslik.core.circles.AskCard.Send,
    read: SusCirclesStore.Read, idle: () -> Unit = {}, sent: (String?) -> Unit,
  ) = signed(w("send") ?: "", "POST", Circles.DECISIONS, card.ask(), read = read, stopped = idle, done = { json ->
    SusCirclesStore.keepSigned(context(), listOf(card), listOf(send))
    sent(json)
  }) { it.decision(card, send) }

  /** The usual [signed]: one change (or several leaves of one kind) under [op], posted to [path]. */
  protected fun signedChange(
    title: String, leaves: List<Map<String, Any?>>, method: String, path: String, about: String, extra: Map<String, Any?>? = null,
    needsServer: Boolean = false, read: SusCirclesStore.Read = SusCirclesStore.Read.FITS, beside: Signing.Beside? = null, done: (String?) -> Unit = { load() },
  ) = signed(title, method, path, about, needsServer, read, {}, null, done) { s -> s.change(leaves.first()["op"] as String, leaves, extra, beside) }

  /** Signs and sends a [Save] core made: its route, leaves and content; the names it signs are in this phone's log at once. */
  protected fun save(
    title: String, s: Save, needsServer: Boolean = false, read: SusCirclesStore.Read = SusCirclesStore.Read.FITS, beside: Signing.Beside? = null, done: (String?) -> Unit = { load() },
  ) {
    SusCirclesStore.log(context())?.let { log -> s.texts.forEach { (hash, text) -> log.putContent(hash, text) } }
    signedChange(title, s.leaves, s.method, s.path, s.about, s.extra(), needsServer, read, beside, done)
  }

  override fun sent(w: Circles.Write, json: String) {
    SusCirclesStore.sayUnsent(context(), w, json)
    if (!isDestroyed) SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) load() }
  }

  override fun refused(w: Circles.Write, e: GatewayError) {
    SusCirclesStore.askAgain(context(), w)
    refusedWrite(e)
  }

  override fun resign(w: Circles.Write): Boolean {
    if (isDestroyed) return false
    SusCirclesStore.resignQueued(this, tdlib, w, answer?.optString("title").orEmpty())
    return true
  }

  override fun moved() {
    // only a page that shows them: a rebuild would take a field's keyboard away
    if (showsNarrowings && ready) rebuild()
  }

  /**
   * A tab of the Circles hub is no screen of the stack itself: what it opens goes on the stack of the page hosting it
   * ([getParentOrSelf]), as from any other circles screen.
   */
  override fun navigateTo(c: org.thunderdog.challegram.navigation.ViewController<*>): Boolean =
    if (navigationController() == null && parentOrSelf !== this) parentOrSelf.navigateTo(c) else super.navigateTo(c)

  /** Retitled once the answer came (the title is the answer's). */
  protected fun retitle() {
    headerView?.updateTextTitle(id, getName())
  }

  override fun getName(): CharSequence = answer?.optString("title").orEmpty()

  override fun onReady() {
    val rv = getRecyclerView()
    rv.itemAnimator = null
    fit(rv)
    rv.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ -> if (right - left != oldRight - oldLeft) fit(v as androidx.recyclerview.widget.RecyclerView) }
    load()
  }

  /**
   * The list's own room: on a tablet its cards keep to [MAX_WIDTH_DP] in the middle (lines the width of the screen are
   * hard to read), and its end scrolls clear of the gesture bar and the freshness capsule over it (edge to edge).
   */
  private fun fit(rv: androidx.recyclerview.widget.RecyclerView) {
    val apply = { v: View ->
      val list = v as androidx.recyclerview.widget.RecyclerView
      val nav = androidx.core.view.ViewCompat.getRootWindowInsets(list)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
      val side = maxOf(0, (list.width - org.thunderdog.challegram.tool.Screen.dp(MAX_WIDTH_DP)) / 2)
      val bottom = nav + org.thunderdog.challegram.tool.Screen.dp(me.jagajaga.suslik.cache.SusSync.HEIGHT_DP + 32f)
      list.clipToPadding = false
      if (list.paddingLeft != side || list.paddingRight != side || list.paddingBottom != bottom) list.setPadding(side, list.paddingTop, side, bottom)
    }
    if (rv.isAttachedToWindow && rv.width > 0) apply(rv)
    rv.post { if (!isDestroyed) apply(rv) }
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    SusCirclesStore.listener = this
    if (focusedOnce) load()
    focusedOnce = true
    SusCirclesStore.outbox(context())?.wake()
  }

  override fun onBlur() {
    super.onBlur()
    if (SusCirclesStore.listener === this) SusCirclesStore.listener = null
    timePicker?.dismiss()
    timePicker = null
  }

  override fun destroy() {
    super.destroy()
    if (SusCirclesStore.listener === this) SusCirclesStore.listener = null
    timePicker?.dismiss()
    timePicker = null
  }

  /** The time picker on screen: it goes when the page does (a page pushed over it must not sit under a clock). */
  private var timePicker: android.app.Dialog? = null

  /**
   * The system time picker in the app's dialog look ([dialogLook]), on the app's 12/24-hour clock, starting at [at]
   * ("HH:MM" as desk-core keeps times; null: the next full hour); [done] gets the time picked, as desk-core keeps it.
   */
  protected fun pickTime(title: String, at: String?, done: (String) -> Unit) {
    val t = me.jagajaga.suslik.core.circles.SettingsTimes.parse(at) ?: intArrayOf((java.time.LocalTime.now().hour + 1) % 24, 0)
    val dialog = android.app.TimePickerDialog(context(), org.thunderdog.challegram.theme.Theme.dialogTheme(), { _, h, m ->
      done(me.jagajaga.suslik.core.circles.SettingsTimes.wire(h, m))
    }, t[0], t[1], !UI.needAmPm())
    if (title.isNotEmpty()) dialog.setTitle(title)
    dialog.setOnDismissListener { if (timePicker === dialog) timePicker = null }
    timePicker = dialog
    org.thunderdog.challegram.support.ViewSupport.showTimePicker(dialog)
    dialogLook(dialog)
  }

  /**
   * A system picker (dates, times) in the app's look: the cards' rounded corners on the page's filling, and its buttons
   * in sentence case ("Cancel", "OK") like every other button here, not Material 2's capitals.
   */
  protected fun dialogLook(dialog: android.app.AlertDialog) {
    val card = me.jagajaga.suslik.ui.glass.GlassCards.card(me.jagajaga.suslik.ui.glass.GlassCards.RADIUS_DP + 10f)
    dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(card, org.thunderdog.challegram.tool.Screen.dp(20f)))
    // the picker's coloured header is square: the window's rounded outline clips it
    dialog.window?.decorView?.clipToOutline = true
    for (b in intArrayOf(android.content.DialogInterface.BUTTON_POSITIVE, android.content.DialogInterface.BUTTON_NEGATIVE)) {
      dialog.getButton(b)?.apply {
        isAllCaps = false
        setTextColor(org.thunderdog.challegram.theme.Theme.getColor(org.thunderdog.challegram.theme.ColorId.textNeutral))
      }
    }
  }

  /** One line to type, [hint] in the empty field; [done] false keeps the field open in red. [needed]: Save is grey while nothing is typed. */
  protected fun ask(title: String, value: String, hint: String = title, needed: Boolean = false, done: (String) -> Boolean) {
    val field = openInputAlert(title, hint, R.string.Save, R.string.Cancel, value, { _, typed -> done(typed.trim()) }, true)
    if (!needed || field == null) return
    val allow = {
      field.rootView.findViewById<View>(android.R.id.button1)?.let { save ->
        save.isEnabled = field.text.isNotBlank()
        save.alpha = if (save.isEnabled) 1f else 0.4f
      }
      Unit
    }
    field.post { allow() }
    field.editText.addTextChangedListener(object : android.text.TextWatcher {
      override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
      override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
      override fun afterTextChanged(s: android.text.Editable?) = allow()
    })
  }

  /**
   * Several of [options] ticked in Telegram X's own sheet ([ticked] as they are now), Save and Cancel in the answer's
   * words; [picked] gets the indexes ticked when he saves. [atLeastOne]: Save with nothing ticked does nothing.
   */
  protected fun pickMany(title: String, options: List<String>, ticked: List<Boolean>, atLeastOne: Boolean = false, picked: (List<Int>) -> Unit) {
    val group = R.id.btn_suslikContourPick
    val items = options.mapIndexed { i, n -> ListItem(ListItem.TYPE_CHECKBOX_OPTION, i + 1, 0, n, i + 1, ticked.getOrElse(i) { false }) }
    val b = org.thunderdog.challegram.navigation.SettingsWrapBuilder(group).addHeaderItem(title).setRawItems(items)
      .setAllowResize(items.size > 8).setIntDelegate { _, result ->
        val chosen = options.indices.filter { result.get(it + 1) == it + 1 }
        if (!atLeastOne || chosen.isNotEmpty()) picked(chosen)
      }
    w("save")?.let { b.setSaveStr(it) }
    w("cancel")?.let { b.setCancelStr(it) }
    showSettings(b)
  }

  /** The circles [person] is in, by their signed names ("Close friends, Work"); null in none. */
  protected fun circlesLine(person: String?): String? {
    val log = SusCirclesStore.log(context()) ?: return null
    return person?.let { log.circlesOf(it) }?.takeIf { it.isNotEmpty() }?.joinToString(", ") { circleName(it).orEmpty() }
  }

  /** A recovery or device code to type: kept from the keyboard's memory, autofill and screenshots, its dialog's window too. */
  protected fun askCode(title: String, done: (String) -> Boolean) {
    val field = openInputAlert(title, "", R.string.Save, R.string.Cancel, "", { _, typed -> done(typed.trim()) }, true) ?: return
    me.jagajaga.suslik.secure.SusSecretsPage.secretField(field.editText, android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
    if (me.jagajaga.suslik.settings.SusDemo.isActive) return
    val secure = {
      val root = field.rootView
      (root.layoutParams as? android.view.WindowManager.LayoutParams)?.let { p ->
        p.flags = p.flags or android.view.WindowManager.LayoutParams.FLAG_SECURE
        (root.context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).updateViewLayout(root, p)
      }
    }
    if (field.isAttachedToWindow) secure() else field.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
      override fun onViewAttachedToWindow(v: View) { v.post { if (v.isAttachedToWindow) secure() } }
      override fun onViewDetachedFromWindow(v: View) {}
    })
  }

  /** Whether this page ever shows a recovery or device code, which gives the front desk away: then no screenshot, recording or recents picture. */
  protected open fun codeShown(): Boolean = false

  override fun shouldDisallowScreenshots(): Boolean = super.shouldDisallowScreenshots() || codeShown() && !me.jagajaga.suslik.settings.SusDemo.isActive

  /** A GET, cache first, then the replayed log; [show] gets the answer. */
  protected fun loadWithLog(path: String, show: (JSONObject) -> Unit) {
    api("GET", path) { o ->
      answer = o
      show(o)
      retitle()
      rebuild()
    }
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) logCame() }
  }

  /** The log is here: a title can follow it (a person's name, Settings once circles is set up), and so can the contours. */
  protected open fun logCame() {
    retitle()
    if (contoursWanted && contourPage == null) loadContours()
    rebuild()
  }

  companion object {
    const val ROW_CHIPS = ListItem.TYPE_CUSTOM - 1
    const val ROW_QR = ListItem.TYPE_CUSTOM - 2
    const val ROW_TEXT = ListItem.TYPE_CUSTOM - 3
    /** An off button's tile ([button] not enabled): the grey tile, dimmed. */
    val OFF_TILE = SusMemoryRows.GREY and 0x00FFFFFF or 0x4D000000
    /** An off button's text: the row's own text colour at this alpha. */
    const val OFF_TEXT_ALPHA = .4f
    /** A [check] row's box column: the box's own tap target, wider than 48 dp. */
    const val CHECK_COLUMN_DP = 60

    /** The widest a circles list gets (a tablet): its cards in the middle. */
    const val MAX_WIDTH_DP = 720f
  }
}
