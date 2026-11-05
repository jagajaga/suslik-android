/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.widgets

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.Widget
import me.jagajaga.suslik.core.WidgetPolicy
import me.jagajaga.suslik.core.WidgetState
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.MessageViewGroup
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.theme.ThemeManager
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.widget.PopupLayout
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.Executors

/**
 * Keeps at most one widget alive. Cards are drawn by [SusWidgetBlock] from a snapshot of their last look; the live page,
 * created only once a chat with a widget has stopped scrolling, is a child of its message's row, so it moves with the row
 * in the same frame and leaves with it. Nothing here runs before a widget row is on screen, so a widget can't delay app start.
 *
 * - The most visible card (at least half on screen) goes live when the list is idle; a tap on another makes that one live.
 * - The row scrolling away, the chat closing or another widget going live releases the page, after a last snapshot.
 *   Its state is safe by then: saves reach [WidgetState] at once and the file shortly after.
 * - Full screen moves the same page to [SusWidgetController], so nothing reloads, and back.
 */
object SusWidgetHost {
  private const val TAG = "SusWidget"
  private const val SCAN_DELAY_MS = 350L
  private const val FLUSH_DELAY_MS = 300L
  private const val SNAPSHOT_DELAY_MS = 900L
  private const val MAX_KEPT = 200
  private const val SHOW_ANYWAY_MS = 3000L

  private class Live(val widget: Widget, val chatId: Long, val state: WidgetState) {
    var web: SusWidgetWebView? = null
    var row: MessageViewGroup? = null
    var message: TGMessage? = null
    var painted = false
    var full = false
    var moving = false
  }

  private val main = Handler(Looper.getMainLooper())
  private val io by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "SusWidget").also { it.priority = Thread.MIN_PRIORITY } } }
  private val rows = LinkedHashSet<MessageViewGroup>()
  private val listening = WeakHashMap<RecyclerView, Boolean>()
  private val snapshots = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
  }
  private val loadingSnapshots = HashSet<String>()
  private val failed = HashSet<String>()
  private var live: Live? = null
  private var pinnedId: String? = null
  private var themeId = 0
  private var root: File? = null
  private var sendOpen = false

  private fun rootDir(c: Context): File = root ?: File(c.applicationContext.filesDir, "widgets").also {
    root = it
    it.mkdirs()
    io.execute { prune(it) }
  }

  /** Old widgets' files go when there are many: newest kept. */
  private fun prune(dir: File) {
    val all = dir.listFiles() ?: return
    if (all.size <= MAX_KEPT) return
    all.sortedByDescending { it.lastModified() }.drop(MAX_KEPT).forEach { it.deleteRecursively() }
  }

  /**
   * Whether a touch at these screen coordinates lands in the live page, inline or full screen: then it starts no back
   * swipe and no swipe-to-reply. Only a page inside [scope] (the screen or the list the touch is in) counts, and only one
   * on screen: a page left behind in a chat under another one must not take that one's gestures.
   */
  @JvmStatic fun ownsTouch(rawX: Float, rawY: Float, scope: View?): Boolean {
    val web = live?.web ?: return false
    if (!web.isAttachedToWindow || !web.isShown || web.width <= 0 || web.height <= 0) return false
    if (scope != null) {
      var p = web.parent
      while (p != null && p !== scope) p = p.parent
      if (p == null) return false
    }
    val at = IntArray(2)
    web.getLocationOnScreen(at)
    return rawX >= at[0] && rawX < at[0] + web.width && rawY >= at[1] && rawY < at[1] + web.height
  }

  /** Numbers only, for the CI flow (demo link demo-widget-where). */
  fun logWhere() {
    val l = live
    val web = l?.web
    if (web == null || !web.isAttachedToWindow) {
      Log.i(TAG, "page none")
      return
    }
    val at = IntArray(2)
    web.getLocationOnScreen(at)
    Log.i(TAG, "page at ${at[0]} ${at[1]} ${web.width} ${web.height} full=${if (l.full) 1 else 0} id=${l.widget.id} painted=${if (l.painted) 1 else 0}")
  }

  // ---------------------------------------------------------------- what the card shows

  fun isLive(widgetId: String) = live?.let { it.widget.id == widgetId && it.painted && !it.full } == true
  fun hasFailed(widgetId: String) = widgetId in failed

  private fun snapshotKey(widgetId: String) = "$widgetId/${currentThemeId()}"

  /** The card's last look in this theme; null while it is read from disk (the card is invalidated then) or if none. */
  fun snapshot(view: View, widgetId: String, width: Int, height: Int): Bitmap? {
    val key = snapshotKey(widgetId)
    snapshots.get(key)?.let { return if (it.width == width) it else null }
    if (loadingSnapshots.add(key)) {
      val file = snapshotFile(view.context, widgetId)
      io.execute {
        val bmp = if (file.isFile) runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null
        main.post {
          loadingSnapshots.remove(key)
          if (bmp != null) { snapshots.put(key, bmp); view.invalidate() }
        }
      }
    }
    return null
  }

  private fun snapshotFile(c: Context, widgetId: String) = File(WidgetState.dir(rootDir(c), widgetId), "snap-${currentThemeId()}.webp")

  // ---------------------------------------------------------------- rows (MessageViewGroup)

  /** The row shows [msg] now. */
  @JvmStatic fun bind(row: MessageViewGroup, msg: TGMessage) {
    val l = live
    if (!msg.needSusWidgetRow()) {
      rows.remove(row)
      if (l?.row === row) release()
      return
    }
    rows.add(row)
    (row.parent as? RecyclerView)?.let(::listen)
    if (l != null && !l.full) {
      val id = msg.susWidget?.widget?.id
      if (l.row === row && l.widget.id != id) release()
      else if (l.widget.id == id && l.row !== row) place(l, row, msg)
    }
    schedule()
  }

  @JvmStatic fun attached(row: MessageViewGroup) {
    val msg = row.message
    if (msg != null && msg.needSusWidgetRow()) bind(row, msg)
  }

  @JvmStatic fun detached(row: MessageViewGroup) {
    rows.remove(row)
    val l = live
    if (l != null && !l.full && l.row === row && !l.moving) release()
    schedule()
  }

  private fun listen(rv: RecyclerView) {
    if (listening.put(rv, true) != null) return
    rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
      override fun onScrollStateChanged(view: RecyclerView, state: Int) {
        if (state == RecyclerView.SCROLL_STATE_IDLE) schedule()
      }
    })
  }

  private val scan = Runnable { scan() }
  private fun schedule() {
    main.removeCallbacks(scan)
    main.postDelayed(scan, SCAN_DELAY_MS)
  }

  private fun visibleFraction(row: MessageViewGroup): Float {
    val msg = row.message ?: return 0f
    val rv = row.parent as? View ?: return 0f
    if (!row.isAttachedToWindow || !msg.hasSusWidget()) return 0f
    val top = row.top + msg.susWidgetContentTop
    val h = msg.susWidgetContentHeight
    if (h <= 0) return 0f
    val visible = minOf(top + h, rv.height) - maxOf(top, rv.paddingTop)
    return visible.coerceAtLeast(0).toFloat() / minOf(h, rv.height)
  }

  private fun scan() {
    val l = live
    if (l?.full == true) return
    rows.removeAll { !it.isAttachedToWindow }
    if (rows.any { ((it.parent as? RecyclerView)?.scrollState ?: RecyclerView.SCROLL_STATE_IDLE) != RecyclerView.SCROLL_STATE_IDLE }) return
    val pinnedRow = rows.firstOrNull { it.message?.susWidget?.widget?.id == pinnedId && visibleFraction(it) > 0f }
    val keep = l?.row?.takeIf { visibleFraction(it) >= 0.25f }
    val best = pinnedRow ?: keep ?: rows.filter { visibleFraction(it) >= 0.5f }.maxByOrNull { visibleFraction(it) }
    if (best == null) {
      if (l != null) release()
      return
    }
    val msg = best.message ?: return
    val widget = msg.susWidget?.widget ?: return
    if (l?.widget?.id == widget.id) return
    if (widget.id in failed) return
    activate(best, msg, widget)
  }

  /** A tap on a card that is not live (partly off screen, or failed before): this one goes live and stays. */
  fun tapped(row: View?, msg: TGMessage) {
    val widget = msg.susWidget?.widget ?: return
    val group = row?.parent as? MessageViewGroup ?: return
    failed.remove(widget.id)
    pinnedId = widget.id
    if (live?.widget?.id != widget.id) activate(group, msg, widget)
  }

  // ---------------------------------------------------------------- going live

  private fun activate(row: MessageViewGroup, msg: TGMessage, widget: Widget) {
    release()
    val c = row.context
    val dir = rootDir(c)
    val l = Live(widget, msg.chatId, WidgetState.open(dir, widget.id))
    l.row = row
    l.message = msg
    live = l
    val css = themeCss()
    val dark = Theme.isDark()
    themeId = currentThemeId()
    documentOf(msg, widget, dir) { html ->
      if (live !== l) return@documentOf
      if (html == null) { fail(l); return@documentOf }
      io.execute {
        val page = WidgetPolicy.compose(html, css, dark).toByteArray()
        main.post { if (live === l) create(l, page) }
      }
    }
  }

  /** The cached document when its hash fits, else the gateway's. Everything off the main thread. */
  private fun documentOf(msg: TGMessage, widget: Widget, dir: File, done: (String?) -> Unit) {
    val file = File(WidgetState.dir(dir, widget.id), "doc.html")
    io.execute {
      val cached = if (file.isFile) runCatching { file.readText() }.getOrNull() else null
      if (cached != null && sha(cached) == widget.sha256) {
        main.post { done(cached) }
        return@execute
      }
      msg.tdlib().client().send(SusFunctions.GetWidgetDocument(msg.chatId, widget.id)) { r ->
        io.execute {
          val html = (r as? TdApi.Text)?.let { runCatching { JSONObject(it.text).getString("html") }.getOrNull() }
          if (html == null || (widget.sha256.isNotEmpty() && sha(html) != widget.sha256)) {
            Log.w(TAG, "no document for a widget")
            main.post { done(null) }
            return@execute
          }
          runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "doc.tmp")
            tmp.writeText(html)
            tmp.renameTo(file)
          }
          main.post { done(html) }
        }
      }
    }
  }

  private fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

  private fun create(l: Live, page: ByteArray) {
    val row = l.row ?: return
    val at = SystemClock.uptimeMillis()
    val web = try {
      SusWidgetWebView(row.context, l.widget.id, page, l.state, Callbacks(l))
    } catch (e: Throwable) { // No web engine on this phone, or it is being updated.
      Log.w(TAG, "no web engine: ${e.javaClass.simpleName}")
      fail(l)
      return
    }
    Log.i(TAG, "page created in ${SystemClock.uptimeMillis() - at} ms")
    l.web = web
    web.alpha = 0f // Over the snapshot once it has painted, so that there is no blank flash.
    web.clipToOutline = true
    web.outlineProvider = RoundedBottom
    l.message?.let { place(l, row, it) }
    web.start()
    // A page that runs but never says it painted (seen once on the emulator, first page of a new process) would take taps
    // while the card still says "Starting…": show it anyway.
    main.postDelayed({
      if (live === l && l.web === web && !l.painted) {
        Log.i(TAG, "page shown without a paint signal")
        Callbacks(l).onPainted(web)
      }
    }, SHOW_ANYWAY_MS)
    if (pinnedId != l.widget.id) pinnedId = null
  }

  private object RoundedBottom : ViewOutlineProvider() {
    override fun getOutline(view: View, o: Outline) {
      val r = Screen.dp(SusWidgetBlock.RADIUS_DP)
      o.setRoundRect(0, -r, view.width, view.height, r.toFloat())
    }
  }

  private fun place(l: Live, row: MessageViewGroup, msg: TGMessage) {
    val web = l.web
    l.row = row
    l.message = msg
    if (web == null) return
    l.moving = true
    (web.parent as? ViewGroup)?.removeView(web)
    l.moving = false
    row.setSuslikWidgetView(web, msg.susWidgetContentWidth, msg.susWidgetContentHeight)
  }

  /**
   * The page can't go on (renderer crashed or killed, no engine). Only the page goes: the card says so and a tap starts it
   * again, from its saved state, never by itself, so that a page that crashes every time can't loop. Full screen would be
   * left with nothing in it, so it goes back to the card.
   */
  private fun fail(l: Live) {
    failed.add(l.widget.id)
    val full = if (l.full) l.web?.let { currentController(l) as? SusWidgetController } else null
    if (live === l) release(capture = false)
    invalidate(l)
    full?.navigateBack()
  }

  /** Demo only (link demo-widget-crash): kills the live page's renderer, what a crash in the web engine does. */
  fun killRenderer() {
    val web = live?.web ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) web.webViewRenderProcess?.terminate()
  }

  private fun invalidate(l: Live) {
    l.message?.invalidate()
  }

  private class Callbacks(private val l: Live) : SusWidgetWebView.Callbacks {
    override fun onPainted(view: SusWidgetWebView) {
      if (live !== l) return
      l.painted = true
      view.alpha = 1f
      invalidate(l)
      main.removeCallbacks(captureLive)
      main.postDelayed(captureLive, 1500)
    }

    override fun onTouched(view: SusWidgetWebView) {
      main.removeCallbacks(captureLive)
      main.postDelayed(captureLive, SNAPSHOT_DELAY_MS)
    }

    override fun onStateChanged() {
      main.removeCallbacks(flushLive)
      main.postDelayed(flushLive, FLUSH_DELAY_MS)
    }

    override fun onSendRequested(text: String) = askToSend(l, text)
    override fun onLinkTapped(url: String) = UI.post { askToOpen(l, url) }
    override fun onGone(view: SusWidgetWebView) = fail(l)

    /** The chat closed or the row left: unless the page is only moving, it goes. */
    override fun onLeftWindow(view: SusWidgetWebView) {
      if (live === l && !l.moving) main.post { if (live === l && l.web === view && !view.isAttachedToWindow) release(capture = false) }
    }
  }

  private val flushLive = Runnable { live?.let(::flush) }
  private fun flush(l: Live) = io.execute { runCatching { l.state.flush() }.onFailure { Log.w(TAG, "state not written") } }

  private val captureLive = Runnable { live?.let { capture(it) } }

  /** The card's look for when the page is gone. Off screen or unpainted pages have nothing to give. */
  private fun capture(l: Live) {
    val web = l.web ?: return
    if (!l.painted || l.full || web.width <= 0 || web.height <= 0 || !web.isAttachedToWindow) return
    val bmp = try {
      Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888).also { web.draw(Canvas(it)) }
    } catch (e: Throwable) {
      Log.w(TAG, "no snapshot: ${e.javaClass.simpleName}")
      return
    }
    if (blank(bmp)) return
    snapshots.put(snapshotKey(l.widget.id), bmp)
    val file = snapshotFile(web.context, l.widget.id)
    io.execute {
      runCatching {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "snap.tmp")
        FileOutputStream(tmp).use { out ->
          @Suppress("DEPRECATION") bmp.compress(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP, 100, out)
        }
        tmp.renameTo(file)
      }
    }
  }

  /** A capture of nothing must not replace a good snapshot. */
  private fun blank(b: Bitmap): Boolean {
    val stepX = maxOf(1, b.width / 24)
    val stepY = maxOf(1, b.height / 24)
    var y = stepY / 2
    while (y < b.height) {
      var x = stepX / 2
      while (x < b.width) {
        if (b.getPixel(x, y) ushr 24 != 0) return false
        x += stepX
      }
      y += stepY
    }
    return true
  }

  /** The page goes; the card shows its snapshot again. */
  private fun release(capture: Boolean = true) {
    val l = live ?: return
    if (capture) capture(l)
    live = null
    main.removeCallbacks(captureLive)
    main.removeCallbacks(flushLive)
    flush(l)
    val web = l.web
    l.web = null
    if (web != null) {
      l.moving = true
      (web.parent as? ViewGroup)?.removeView(web)
      runCatching { web.destroy() }
      Log.i(TAG, "page released")
    }
    invalidate(l)
  }

  // ---------------------------------------------------------------- full screen

  /** The card's button: the page, live or not, opens full screen. */
  fun openFull(view: View, msg: TGMessage) {
    val widget = msg.susWidget?.widget ?: return
    val c = UI.getContext(view.context) ?: return
    val controller = SusWidgetController(c, msg.tdlib())
    controller.setArguments(SusWidgetController.Args(widget, msg))
    c.navigation().navigateTo(controller)
  }

  /** [content] is the full-screen page's frame. The same page moves there when it is the live one. */
  fun enterFull(content: ViewGroup, msg: TGMessage, widget: Widget) {
    val l = live
    failed.remove(widget.id)
    if (l != null && l.widget.id == widget.id && l.web != null) {
      capture(l)
      l.full = true
      moveToFull(l, content)
      return
    }
    release()
    val dir = rootDir(content.context)
    val n = Live(widget, msg.chatId, WidgetState.open(dir, widget.id))
    n.full = true
    n.message = msg
    live = n
    val css = themeCss()
    val dark = Theme.isDark()
    documentOf(msg, widget, dir) { html ->
      if (live !== n) return@documentOf
      if (html == null) { fail(n); return@documentOf }
      io.execute {
        val page = WidgetPolicy.compose(html, css, dark).toByteArray()
        main.post {
          if (live !== n) return@post
          try {
            n.web = SusWidgetWebView(content.context, widget.id, page, n.state, Callbacks(n))
          } catch (e: Throwable) {
            fail(n)
            return@post
          }
          n.web?.alpha = 0f
          moveToFull(n, content)
          n.web?.start()
        }
      }
    }
  }

  private fun moveToFull(l: Live, content: ViewGroup) {
    val web = l.web ?: return
    l.moving = true
    (web.parent as? ViewGroup)?.removeView(web)
    web.clipToOutline = false
    content.addView(web, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    l.moving = false
    invalidate(l)
  }

  /** Back from full screen: the page returns to its row if that is still on screen, else it goes. */
  fun leaveFull() {
    val l = live ?: return
    if (!l.full) return
    val id = l.widget.id
    val row = rows.firstOrNull { it.message?.susWidget?.widget?.id == id && it.isAttachedToWindow }
    val web = l.web
    if (row == null || web == null) {
      l.full = false
      release(capture = false)
      schedule()
      return
    }
    l.full = false
    web.clipToOutline = true
    web.outlineProvider = RoundedBottom
    row.message?.let { place(l, row, it) }
    invalidate(l)
    main.removeCallbacks(captureLive)
    main.postDelayed(captureLive, SNAPSHOT_DELAY_MS)
  }

  // ---------------------------------------------------------------- what a page may ask, with the owner's tap

  private fun currentController(l: Live): ViewController<*>? {
    val c = l.web?.let { UI.getContext(it.context) } ?: return null
    return c.navigation().currentStackItem
  }

  /** suslik.send: never sent silently. Send, or put it in the composer to edit, or nothing. One question at a time. */
  private fun askToSend(l: Live, text: String) {
    if (live !== l || sendOpen) return
    val c = currentController(l) ?: return
    val msg = l.message ?: return
    sendOpen = true
    Log.i(TAG, "send asks")
    val info = tr("The widget wants to send this to the chat as your message:", "Виджет хочет отправить в чат от вашего имени:") + "\n\n" + text
    val popup = c.showOptions(info,
      intArrayOf(R.id.btn_send, R.id.btn_edit, R.id.btn_cancel),
      arrayOf(tr("Send", "Отправить"), tr("Edit before sending", "Изменить перед отправкой"), tr("Cancel", "Отмена")),
      intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_send_24, R.drawable.baseline_edit_24, R.drawable.baseline_cancel_24)) { _, id ->
      sendOpen = false
      when (id) {
        R.id.btn_send -> { Log.i(TAG, "send confirmed"); sendResult(msg, l.widget, text) }
        R.id.btn_edit -> toComposer(c, msg, text)
      }
      true
    }
    if (popup == null) sendOpen = false
    else popup.setDismissListener(object : PopupLayout.DismissListener {
      override fun onPopupDismiss(popup: PopupLayout) { sendOpen = false }
    })
  }

  private fun sendResult(msg: TGMessage, widget: Widget, text: String) {
    msg.tdlib().client().send(SusFunctions.SendWidgetResult(msg.chatId, widget.id, text, "wr-" + UUID.randomUUID())) { r ->
      if (r is TdApi.Error) UI.post { UI.showToast(tr("Could not send: ", "Не отправлено: ") + r.message, Toast.LENGTH_SHORT) }
    }
  }

  private fun toComposer(from: ViewController<*>, msg: TGMessage, text: String) {
    if (from is SusWidgetController) from.navigateBack()
    val chat = msg.manager().controller()
    UI.post {
      chat.getSuslikInputView()?.let {
        it.setInput(text, true, true)
        it.requestFocus()
      }
    }
  }

  /** A link tapped in a page: only http(s), only after the owner has seen where it goes, and in his browser. */
  private fun askToOpen(l: Live, url: String) {
    if (live !== l) return
    val link = WidgetPolicy.externalLink(url) ?: return
    val c = currentController(l) ?: return
    Log.i(TAG, "link asks")
    c.showOptions(tr("Open this link in the browser?", "Открыть ссылку в браузере?") + "\n\n" + WidgetPolicy.linkHost(link) + "\n" + link.take(160),
      intArrayOf(R.id.btn_openLink, R.id.btn_cancel), arrayOf(tr("Open", "Открыть"), tr("Cancel", "Отмена")),
      intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_open_in_browser_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_openLink) {
        runCatching {
          val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
          c.context().startActivity(intent)
        }
      }
      true
    }
  }

  // ---------------------------------------------------------------- theme

  /**
   * The page's colours: the app's own, as the variables the bot is told to use (plugin suslik-cards). `html:root`, so
   * that they beat a document's own `:root` fallbacks: the bot's sudoku declared dark ones, unreadable on a light card.
   */
  private fun themeCss(): String {
    fun hex(id: Int): String {
      val c = Theme.getColor(id)
      return "#%06x".format(c and 0xFFFFFF)
    }
    val dark = Theme.isDark()
    return "html:root{color-scheme:${if (dark) "dark" else "light"};--bg:${hex(ColorId.background)};--surface:${hex(ColorId.filling)};--card:${hex(ColorId.bubbleIn_background)};" +
      "--text:${hex(ColorId.text)};--muted:${hex(ColorId.textLight)};--border:${hex(ColorId.separator)};--accent:${hex(ColorId.textLink)};" +
      "--accent-fg:${hex(ColorId.fillingPositiveContent)};--ok:${hex(ColorId.online)};--warn:${if (dark) "#e0a92e" else "#c98a00"};--danger:${hex(ColorId.textNegative)}}" +
      "html,body{background:transparent;color:var(--text);font-family:Roboto,'Noto Sans',sans-serif}*{-webkit-tap-highlight-color:transparent}"
  }

  /** A theme change: the live page starts over with the new colours; the old snapshot belongs to the old theme. */
  fun checkTheme() {
    val l = live ?: return
    if (l.full || themeId == currentThemeId()) return
    themeId = currentThemeId()
    main.post {
      if (live === l) {
        release(capture = false)
        schedule()
      }
    }
  }

  private fun currentThemeId() = ThemeManager.instance().currentThemeId()

}
