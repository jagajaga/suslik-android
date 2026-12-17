/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Contours
import me.jagajaga.suslik.core.ContoursQueue
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addNote
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * What every Memory ▸ Contours screen shares (circles phase 1): its words are the answer's (`words`, never the app's
 * own: a key the server does not send leaves its button out), it draws the phone's copy first and asks the server
 * behind it ([pageLoads]: with nothing saved the page says why in its middle), its changes go through
 * [SusContoursStore] (queued with an Idempotency-Key, or, for what needs the server, sent at once and refused offline
 * with `words.needsServer`), and what waits is tried again every few seconds while it is open. A description change,
 * merge, split, delete or add first shows the server's preview (its cost sentence and what becomes stricter) and asks
 * with the preview's own button. Rows are the Memory page's ([SusMemoryRows]): no one-off styling.
 */
// feature: contours.review, contours.edit, contours.floors, contours.quote, statements.edit
abstract class SusContoursBase(context: Context, tdlib: Tdlib) : SusList(context, tdlib), SusContoursStore.Listener {
  override val pageLoads: Boolean get() = true

  /** The words of the answer on screen. */
  protected abstract val words: Contours.Words

  /** Asks the screen's answers again (cache first). */
  protected abstract fun load()

  protected val queue: ContoursQueue get() = SusContoursStore.queue(context())

  /** A key's text: this answer's, else the page's kept one; null leaves the button out. */
  protected fun w(key: String): String? = words.get(key) ?: SusContoursStore.keptWords(context()).get(key)

  private val retry = Runnable { if (!isDestroyed && isFocused) flush() }

  protected fun flush() {
    SusContoursStore.flush(context(), tdlib) { reached ->
      if (isDestroyed) return@flush
      UI.removePendingRunnable(retry)
      if (!reached && isFocused) UI.post(retry, ContoursQueue.RETRY_MS)
    }
  }

  /** A change that can wait: drawn at once, sent now or when the server can be reached. */
  protected fun send(r: Contours.Request) {
    if (!SusContoursStore.enqueue(context(), tdlib, r)) {
      // never reached: what needs the server goes through sendNow
      android.util.Log.w("Suslik", "contours: $r needs the server")
      return
    }
    onQueued()
  }

  /** A change was queued: the answer on screen drawn again with it laid over. */
  protected open fun onQueued() = rebuild()

  /** What needs the server first: [then] gets its answer; unreachable, the cached `words.needsServer`. */
  protected fun sendNow(r: Contours.Request, then: (String) -> Unit) {
    SusContoursStore.now(tdlib, r) { json, error, body, unreachable ->
      if (isDestroyed) return@now
      when {
        json != null -> { then(json); signContoursAfter(r) }
        unreachable -> needsServer()
        error != null -> refused(r, error, body)
      }
    }
  }

  /** Offline (or the server out of reach): the cached `words.needsServer`. */
  protected fun needsServer() {
    UI.showToast(w(Contours.W_NEEDS_SERVER) ?: PlainReason.OFFLINE, Toast.LENGTH_LONG)
  }

  /**
   * [preview] first: the server's cost sentence and what becomes stricter, asked with its own button (red for what
   * takes something away), then [then]. Offline: `words.needsServer`, nothing asked.
   */
  protected fun withPreview(preview: Contours.Request, red: Boolean, then: () -> Unit) {
    sendNow(preview) { json ->
      val p = runCatching { Contours.parsePreview(json) }.getOrNull()
      if (p == null || p.confirm.isEmpty()) {
        UI.showToast(PlainReason.UNREADABLE, Toast.LENGTH_LONG)
        return@sendNow
      }
      if (SusDemo.isActive) android.util.Log.i("Suslik", "contours preview: ${p.items} items, confirm=${p.confirm}")
      val cancel = w(Contours.W_CANCEL) ?: org.thunderdog.challegram.core.Lang.getString(R.string.Cancel)
      showOptions(p.question(), intArrayOf(R.id.btn_suslikContourConfirm, R.id.btn_cancel), arrayOf(p.confirm, cancel),
        intArrayOf(if (red) ViewController.OptionColor.RED else ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(if (red) R.drawable.baseline_delete_24 else R.drawable.baseline_check_24, R.drawable.baseline_cancel_24)) { _, id ->
        if (id == R.id.btn_suslikContourConfirm) then()
        true
      }
    }
  }

  /** One line to type (a name, a description, a statement); [done] false keeps the field open in red. */
  protected fun ask(title: String, value: String, done: (String) -> Boolean) {
    openInputAlert(title, title, R.string.Save, R.string.Cancel, value, { _, typed -> done(typed.trim()) }, true)
  }

  /** The other contours to pick one of ([picked] its id), in his order. */
  protected fun pickContour(title: String?, list: List<Pair<String, String>>, picked: (String) -> Unit) {
    if (list.isEmpty()) return
    choose(list.map { it.second }) { i -> picked(list[i].first) }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contours pick ${title.orEmpty()}: ${list.size}")
  }

  /** Several contours to tick ([picked] the ticked ids, in his order); the sheet's button is `words.save`. */
  protected fun pickContours(title: String, all: List<Contours.Named>, ticked: List<String>, picked: (List<String>) -> Unit) {
    val group = R.id.btn_suslikContourPick
    val items = all.mapIndexed { i, c -> ListItem(ListItem.TYPE_CHECKBOX_OPTION, i + 1, 0, c.name, i + 1, c.id in ticked) }
    val b = org.thunderdog.challegram.navigation.SettingsWrapBuilder(group).addHeaderItem(title).setRawItems(items)
      .setAllowResize(items.size > 8).setIntDelegate { _, result ->
        picked(all.filterIndexed { i, _ -> result.get(i + 1) == i + 1 }.map { it.id })
      }
    w(Contours.W_SAVE)?.let { b.setSaveStr(it) }
    w(Contours.W_CANCEL)?.let { b.setCancelStr(it) }
    showSettings(b)
  }

  /** The server refused a change for good: its own sentence (a statement naming someone, a stale version…). */
  override fun refused(r: Contours.Request, e: GatewayError, body: String) {
    if (isDestroyed) return
    UI.showToast(PlainReason.of(e.status, e.message), Toast.LENGTH_LONG)
    load()
  }

  override fun answered(r: Contours.Request, json: String) {
    if (!isDestroyed) load()
    signContoursAfter(r)
  }

  /**
   * Circles phase 2: after a change to the contours themselves (not a label or a floor), the release path needs a
   * signed contours.set with every contour's flags as they are now (me.jagajaga.suslik.circles.SusCirclesStore).
   */
  // feature: contours.edit
  protected fun signContoursAfter(r: Contours.Request) {
    if (r.method == "GET" || r.path == Contours.LABELS || r.path == Contours.FLOORS || r.path.startsWith(Contours.STATEMENTS) || r.path == Contours.PREVIEW) return
    if (!r.path.startsWith(Contours.PATH)) return
    me.jagajaga.suslik.circles.SusCirclesStore.signContours(this, tdlib, SusContoursStore.keptPage(context()))
  }

  /**
   * Circles phase 2: "Who may be told" for a statement or a quotable fact, only on a device that approves with a
   * verified log (and once the server's words carry the label).
   */
  // feature: statements.edit, contours.quote
  protected fun whoMayKnowLabel(): String? = w(Contours.W_WHO_MAY_KNOW)?.takeIf {
    me.jagajaga.suslik.circles.SusCirclesStore.log(context())?.verified() == true &&
      me.jagajaga.suslik.circles.SusCirclesStore.deviceState(context()) == me.jagajaga.suslik.core.circles.CircleLog.DeviceState.APPROVER
  }

  /**
   * The circles that may be told [obj] (statement:<st> or quote:<key>), ticked as its newest mark has them; Save signs
   * the mark [leafFor] builds (statement.mark / quote.mark) about [text], with [extra] (a content row) beside it.
   */
  protected fun whoMayKnow(obj: String, text: String, leafFor: (me.jagajaga.suslik.core.circles.CircleLog, List<String>) -> Map<String, Any?>, extra: Map<String, Any?>?) {
    val l = me.jagajaga.suslik.circles.SusCirclesStore.log(context()) ?: return
    val label = whoMayKnowLabel() ?: return
    val circles = l.circles().map { Contours.Named.of(it, l.circleName(it) ?: it) }
    val receivers = l.state().latest("release", obj)?.body()?.get("receivers") as? Map<*, *>
    val ticked = (receivers?.get("circles") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
    pickContours(label, circles, ticked) { ids ->
      val leaf = leafFor(l, ids)
      val store = me.jagajaga.suslik.circles.SusCirclesStore
      // the text itself, then everyone who may be told it and the contours it comes from, each under its signed name
      val a = try {
        store.signing(context(), null).change(leaf["op"] as String, listOf(leaf), extra, me.jagajaga.suslik.core.circles.Signing.Beside().text(text))
      } catch (e: RuntimeException) {
        return@pickContours store.sayRefused(context(), e)
      }
      store.signed(this, tdlib, w(Contours.W_SAVE) ?: label, label, a, "POST", me.jagajaga.suslik.core.circles.Circles.CHANGES, obj,
        me.jagajaga.suslik.circles.SusCirclesStore.Read.FITS, false,
        { e -> if (e != null) UI.showToast(PlainReason.of(e.status, e.message), Toast.LENGTH_LONG) }, {}) { if (!isDestroyed) rebuild() }
    }
  }

  /** Rows are the Memory page's rows. */
  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
    if (SusMemoryRows.bind(item, view)) return
    when (item.viewType) {
      ListItem.TYPE_VALUED_SETTING_COMPACT -> {
        val v = item.data as? Value ?: return
        view.setSuslikIconTile(v.tile)
        view.setData(v.value)
        view.contentDescription = item.string.toString() + ", " + v.value
      }
      ListItem.TYPE_RADIO_SETTING -> {
        val t = item.data as? Toggle ?: return
        view.setSuslikIconTile(t.tile)
        view.toggler.setRadioEnabled(t.on, isUpdate)
        view.contentDescription = item.string.toString()
      }
      ListItem.TYPE_SETTING -> {
        val tile = (item.data as? Tile)?.tile ?: SusMemoryRows.BLUE
        view.setSuslikIconTile(tile)
        view.contentDescription = item.string
      }
    }
  }

  /**
   * One row of chips under an item (the app's action chips, [me.jagajaga.suslik.ui.SusChipsView]): each chip's tap, and
   * which chips are drawn as on (a mark that is set).
   */
  protected class Chips(val chips: List<Pair<me.jagajaga.suslik.ui.SusChipsView.Chip, () -> Unit>>, val on: Set<Int> = emptySet())

  protected fun chipsRow(id: Int, chips: Chips): ListItem = ListItem(ROW_CHIPS, id).setData(chips)

  override fun createRow(type: Int): View = me.jagajaga.suslik.ui.SusChipsView(context()).also {
    // the card's filling under the chips, as under every other row of the card
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.filling, this)
  }

  override fun bindRow(item: ListItem, view: View) {
    val v = view as? me.jagajaga.suslik.ui.SusChipsView ?: return
    val c = item.data as? Chips ?: return
    v.chips = c.chips.map { it.first }
    v.marked = c.on
    v.onChip = { i -> c.chips.getOrNull(i)?.second?.invoke() }
  }

  /** A value beside its label (a share of the contour's items). */
  protected class Value(val value: String, val tile: Int)

  protected fun valued(id: Int, icon: Int, label: String, v: Value): ListItem =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, label, false).setData(v)

  /** A switch row: its label (one line, the switch beside it), on or off. */
  protected class Toggle(val on: Boolean, val tile: Int, val payload: Any? = null)

  /** An action row's tile colour and what it acts on. */
  protected class Tile(val tile: Int, val payload: Any? = null)

  protected fun toggle(id: Int, icon: Int, label: String, t: Toggle): ListItem =
    ListItem(ListItem.TYPE_RADIO_SETTING, id, icon, label, false).setData(t)

  protected fun button(id: Int, icon: Int, label: String, tile: Int = SusMemoryRows.BLUE, payload: Any? = null): ListItem =
    ListItem(ListItem.TYPE_SETTING, id, icon, label, false).setData(Tile(tile, payload))

  protected fun payload(item: ListItem?): Any? = when (val d = item?.data) {
    is Tile -> d.payload
    is Toggle -> d.payload
    is SusMemoryRows.Info -> d.payload
    else -> null
  }

  /** The answer's own sentence about the page (a note), or a red one. */
  protected fun MutableList<ListItem>.text(s: String?, warning: Boolean = false) {
    if (!s.isNullOrBlank()) addNote(s, if (warning) ColorId.textNegative else 0)
  }

  /** The title is the answer's: set again once it came. */
  protected fun retitle() {
    headerView?.updateTextTitle(id, getName())
  }

  override fun onReady() {
    getRecyclerView().itemAnimator = null
    load()
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    SusContoursStore.listener = this
    if (focusedOnce) load()
    focusedOnce = true
    flush()
  }

  override fun onBlur() {
    super.onBlur()
    if (SusContoursStore.listener === this) SusContoursStore.listener = null
    UI.removePendingRunnable(retry)
  }

  override fun destroy() {
    super.destroy()
    if (SusContoursStore.listener === this) SusContoursStore.listener = null
    UI.removePendingRunnable(retry)
  }

  companion object {
    private const val ROW_CHIPS = ListItem.TYPE_CUSTOM - 1
  }
}
