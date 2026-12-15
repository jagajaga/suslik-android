/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.CircleWords
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addNote
import me.jagajaga.suslik.ui.SusChipsView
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
 * app's action chips ([SusChipsView]), with no styling of its own. Signed writes go through [SusCirclesStore.signed].
 */
// feature: asks.list, circles.edit, askers.list
abstract class SusCirclesBase(context: Context, tdlib: Tdlib) : SusList(context, tdlib), SusCirclesStore.Listener {
  override val pageLoads: Boolean get() = true

  /** The answer on screen. */
  protected var answer: JSONObject? = null

  /** The app-local words (§15.2). */
  protected val cw: CircleWords get() = SusCirclesStore.words

  /** A key's text from the answer's `words`, with its {placeholders} filled from [args]; null leaves the control out. */
  protected fun w(key: String, vararg args: Pair<String, String>): String? {
    var s = answer?.optJSONObject("words")?.optString(key)?.takeIf { it.isNotBlank() } ?: return null
    for ((k, v) in args) s = s.replace("{$k}", v)
    return s
  }

  /** A counted word ("<key>#<form>", the form by [me.jagajaga.suslik.core.circles.Plural]) with {n} and [args] filled. */
  protected fun wn(key: String, n: Number, vararg args: Pair<String, String>): String? {
    var s = me.jagajaga.suslik.core.circles.Plural.word(answer?.optJSONObject("words"), key, n.toLong()) ?: return null
    for ((k, v) in args) s = s.replace("{$k}", v)
    return s
  }

  /** A name from the verified log, else the app-local "Unverified". */
  protected fun personName(id: String?): String = id?.let { SusCirclesStore.log(context())?.personName(it) } ?: cw.get("card.unverified_name").orEmpty()

  protected fun circleName(id: String?): String? = id?.let { SusCirclesStore.log(context())?.circleName(it) ?: cw.get("card.unverified_name") }

  protected abstract fun load()

  /** The answer's own sentence (a note), or a red one. */
  protected fun MutableList<ListItem>.text(s: String?, warning: Boolean = false) {
    if (!s.isNullOrBlank()) addNote(s, if (warning) ColorId.textNegative else 0)
  }

  /** False while this device is suspended (a recovery is removing it): no approve action is offered. */
  protected fun mayApprove(): Boolean = !SusCirclesStore.suspended(context())

  /** The approver banner and the head-behind alarm, app-local, above everything else. */
  protected fun MutableList<ListItem>.banners() {
    SusCirclesStore.alarm()?.let { (title, text) -> addNote("$title. $text", ColorId.textNegative) }
    SusCirclesStore.banner(context(), answer?.optJSONObject("words"))?.let { addNote(it, 0) }
    // an approver change an older version had queued was dropped: say it was not sent, once, in the answer's words
    if (answer != null && SusCirclesStore.takeDroppedApprover(context()) > 0)
      listOfNotNull(w("result.refused"), w("needsServer")).joinToString("\n").takeIf { it.isNotEmpty() }?.let { UI.showToast(it, Toast.LENGTH_LONG) }
  }

  /**
   * A row: the title over its lines (the Memory page's row); with no lines, the plain setting row whose title wraps,
   * so a text alone sits in a row of its own height instead of one that keeps room for lines it does not have.
   */
  protected fun row(id: Int, icon: Int, title: String, lines: String? = null, tile: Int = SusMemoryRows.BLUE, payload: Any? = null, negative: Boolean = false): ListItem =
    if (lines.isNullOrEmpty()) ListItem(ListItem.TYPE_SETTING, id, icon, title, false).setData(Tile(tile, payload))
      .apply { if (negative) setTextColorId(org.thunderdog.challegram.theme.ColorId.textNegative) }
    else SusMemoryRows.row(id, icon, SusMemoryRows.Info(title, lines, tile, negative = negative, payload = payload))

  /** A tappable one-line row (Telegram X's setting row with the tile). */
  protected fun button(id: Int, icon: Int, label: String, tile: Int = SusMemoryRows.BLUE, payload: Any? = null): ListItem =
    ListItem(ListItem.TYPE_SETTING, id, icon, label, false).setData(Tile(tile, payload))

  protected class Tile(val tile: Int, val payload: Any?)

  protected fun payload(item: ListItem?): Any? = when (val d = item?.data) {
    is Tile -> d.payload
    is SusMemoryRows.Info -> d.payload
    is Toggle -> d.payload
    else -> null
  }

  /**
   * A card's answer, each line labelled under it: what the asker will see ("Dana will see this"), then the same answer
   * in his own language when it differs ("In your language": the preview is no translation, §15). None without a body.
   */
  protected fun answerRows(c: me.jagajaga.suslik.core.circles.AskCard, person: String, payload: Any? = null): List<ListItem> {
    if (!c.hasBody()) return emptyList()
    val rows = ArrayList<ListItem>()
    rows += row(R.id.btn_suslikAsksBody, R.drawable.baseline_send_24, c.bodyText(), w("askerWillSee", "person" to person), SusMemoryRows.BLUE, payload)
    c.preview()?.takeIf { it.isNotBlank() && it != c.bodyText() }?.let {
      rows += row(R.id.btn_suslikAsksBody, R.drawable.baseline_translate_24, it, w("label.inYourLanguage"), SusMemoryRows.GREY, payload)
    }
    return rows
  }

  /** A switch row. */
  protected class Toggle(val on: Boolean, val tile: Int, val payload: Any? = null)

  protected fun toggle(id: Int, icon: Int, label: String, t: Toggle): ListItem = ListItem(ListItem.TYPE_RADIO_SETTING, id, icon, label, false).setData(t)

  /**
   * The fixed "someone else's words" component (§15.1): an asker's question, shown literally but with control, format
   * and private-use characters stripped and its lines capped, so nobody else's text can pose as the app's; a machine
   * translation sits inside it, labelled as such.
   */
  protected fun foreign(id: Int, text: String, translation: String?, payload: Any? = null): ListItem {
    val shown = me.jagajaga.suslik.core.circles.AskText.foreign(text)
    // a translation is never shown unlabelled: without the word it stays out
    val lines = translation?.let { t -> w("label.machineTranslation")?.let { it + ": " + me.jagajaga.suslik.core.circles.AskText.foreign(t) } }
    return row(id, R.drawable.baseline_format_quote_close_24, shown, lines, SusMemoryRows.GREY, payload)
  }

  // ---------------------------------------------------------------- the chips under a card

  protected class Chips(val chips: List<Pair<SusChipsView.Chip, () -> Unit>>)

  protected fun chipsRow(id: Int, chips: Chips): ListItem = ListItem(ROW_CHIPS, id).setData(chips)

  /** A QR code row: the code drawn from [text] (an invite link, a device key, the pins), on the card's filling. */
  protected fun qrRow(id: Int, text: String): ListItem = ListItem(ROW_QR, id).setData(QrText(text))

  protected class QrText(val text: String)

  override fun createRow(type: Int): View = if (type == ListItem.TYPE_CUSTOM - ROW_QR) android.widget.ImageView(context()).also {
    val side = org.thunderdog.challegram.tool.Screen.dp(240f)
    it.layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, side + org.thunderdog.challegram.tool.Screen.dp(32f))
    it.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
    it.setPadding(0, org.thunderdog.challegram.tool.Screen.dp(16f), 0, org.thunderdog.challegram.tool.Screen.dp(16f))
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.filling, this)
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
    val v = view as? SusChipsView ?: return
    val c = item.data as? Chips ?: return
    v.chips = c.chips.map { it.first }
    v.marked = emptySet()
    v.onChip = { i -> c.chips.getOrNull(i)?.second?.invoke() }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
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
      ListItem.TYPE_SETTING -> {
        view.setSuslikIconTile((item.data as? Tile)?.tile ?: SusMemoryRows.BLUE)
        view.setAllowMultiLineName(true)
        view.contentDescription = item.string
      }
    }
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
      // a refusal desk-core words itself in the owner's language (clock, ts_order, person_has_asker): its own words
      Circles.refusalWords(e) != null -> UI.showToast(Circles.refusalWords(e), Toast.LENGTH_LONG)
      // a clock refusal without words: how far off this device is
      e.code == "clock" && e.serverTime > 0 -> UI.showToast(Circles.clockLine(e.serverTime, System.currentTimeMillis(),
        cw.get("clock.ahead").orEmpty(), cw.get("clock.behind").orEmpty()), Toast.LENGTH_LONG)
      else -> UI.showToast(PlainReason.of(e.status, e.message), Toast.LENGTH_LONG)
    }
    load()
  }

  /** Signs and sends one Save of this screen (one biometric); see [SusCirclesStore.signed]. */
  protected fun signed(
    title: String, op: String, leaves: List<Map<String, Any?>>, method: String, path: String, about: String,
    extra: Map<String, Any?>? = null, direct: Boolean = false, needsServer: Boolean = false, done: (String?) -> Unit = { load() },
  ) {
    SusCirclesStore.signed(this, tdlib, title, answer?.optString("title").orEmpty(), op, leaves, extra, method, path, about, direct, needsServer,
      { e -> refusedWrite(e) }) { json -> if (!isDestroyed) done(json) }
  }

  override fun sent(w: Circles.Write, json: String) {
    if (!isDestroyed) SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) load() }
  }

  override fun refused(w: Circles.Write, e: GatewayError) = refusedWrite(e)

  override fun resign(w: Circles.Write) {
    if (!isDestroyed) SusCirclesStore.resignQueued(this, tdlib, w, answer?.optString("title").orEmpty())
  }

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
    SusCirclesStore.flush(context(), tdlib)
  }

  override fun onBlur() {
    super.onBlur()
    if (SusCirclesStore.listener === this) SusCirclesStore.listener = null
  }

  override fun destroy() {
    super.destroy()
    if (SusCirclesStore.listener === this) SusCirclesStore.listener = null
  }

  /** One line to type, [hint] in the empty field; [done] false keeps the field open in red. */
  protected fun ask(title: String, value: String, hint: String = title, done: (String) -> Boolean) {
    openInputAlert(title, hint, R.string.Save, R.string.Cancel, value, { _, typed -> done(typed.trim()) }, true)
  }

  /** A GET, cache first, then the replayed log; [show] gets the answer. */
  protected fun loadWithLog(path: String, show: (JSONObject) -> Unit) {
    api("GET", path) { o ->
      answer = o
      show(o)
      retitle()
      rebuild()
    }
    // a title can be a name from the log (a person's page): it follows the log once it is here
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) { retitle(); rebuild() } }
  }

  companion object {
    const val ROW_CHIPS = ListItem.TYPE_CUSTOM - 1
    const val ROW_QR = ListItem.TYPE_CUSTOM - 2

    /** The widest a circles list gets (a tablet): its cards in the middle. */
    const val MAX_WIDTH_DP = 720f
  }
}
