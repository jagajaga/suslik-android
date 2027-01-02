/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 *
 * Behaviour modelled on official Telegram for Android's TextSelectionHelper (DrKLO/Telegram,
 * GPLv2 or later); independent implementation on top of Telegram X's own text engine.
 */
package me.jagajaga.suslik.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import androidx.recyclerview.widget.RecyclerView
import android.os.Build
import android.os.SystemClock
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.HapticFeedbackConstants
import android.widget.Magnifier
import android.widget.Toast
import me.jagajaga.suslik.core.SelectionLayout
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import tgx.td.textOrCaption

/**
 * Selection of text inside a message bubble: highlight, two drag handles with a magnifier,
 * word snapping until the finger rests inside a word, and a floating Copy / Comment / Quote / Share / Select all
 * toolbar (Quote = Telegram's reply bar quoting the selected part; Comment = ui/comments). One selection at a time; it follows the bubble while the chat scrolls.
 */
// feature: chat.selection.text
object SusTextSelection {
  private var message: TGMessage? = null
  private var viewRef: WeakReference<MessageView>? = null
  private var selStart = 0
  private var selEnd = 0
  private var layout: SelectionLayout? = null
  private var actionMode: ActionMode? = null
  private var magnifier: Magnifier? = null

  private const val NONE = 0
  private const val START = 1
  private const val END = 2
  private var dragging = NONE
  private var charPrecision = false
  private var lastOffset = -1
  private var restingSince = 0L
  /** Where the finger took the handle, from the caret's middle: kept while dragging (as Android's own handles do). */
  private var grabDx = 0f
  private var grabDy = 0f

  // Telegram-style: long-press on the text of a selected message starts selection at the word.
  private var pendingLongPress: Runnable? = null
  private var downX = 0f
  private var downY = 0f
  private var gestureDrag = false
  private var anchorStart = 0
  private var anchorEnd = 0

  private val startHandle = RectF()
  private val endHandle = RectF()
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val path = Path()
  private var attached: RecyclerView? = null
  /** Handle anchors in the bubble's coordinates: start x/bottom, end x/bottom. */
  private val anchors = FloatArray(4)
  private var hasAnchors = false

  /** Handles live in the list's overlay, so they are never clipped by the bubble's row. */
  private val overlay = object : Drawable() {
    override fun draw(c: Canvas) {
      val v = currentView() ?: return
      if (!hasAnchors) return
      val dx = v.left + v.translationX
      val dy = v.top + v.translationY
      handlePaint.color = Theme.getColor(ColorId.textLink)
      val radius = Screen.dp(9f).toFloat()
      drawHandle(c, anchors[0] + dx, anchors[1] + dy, radius, true, startHandle)
      drawHandle(c, anchors[2] + dx, anchors[3] + dy, radius, false, endHandle)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
  }

  private val scroll = object : RecyclerView.OnScrollListener() {
    override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
      rv.invalidate()
      actionMode?.invalidateContentRect() // the toolbar follows the bubble
    }
  }

  /** Catches touches on the handles anywhere in the list (they may hang below the bubble's row). */
  private val touches = object : RecyclerView.OnItemTouchListener {
    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
      if (message == null || e.actionMasked != MotionEvent.ACTION_DOWN) return false
      val v = currentView() ?: return false
      val startFirst = selStart <= selEnd
      dragging = when {
        startHandle.contains(e.x, e.y) -> if (startFirst) START else END
        endHandle.contains(e.x, e.y) -> if (startFirst) END else START
        else -> NONE
      }
      if (dragging == NONE) return false
      if (selStart > selEnd) { val t = selStart; selStart = selEnd; selEnd = t }
      val caret = layout?.caret(if (dragging == START) selStart else selEnd, dragging == END)
      grabDx = if (caret != null) e.x - v.left - v.translationX - caret.x else 0f
      grabDy = if (caret != null) e.y - v.top - v.translationY - (caret.top + caret.bottom) / 2f else Screen.dp(26f).toFloat()
      charPrecision = false
      lastOffset = -1
      restingSince = SystemClock.uptimeMillis()
      rv.parent?.requestDisallowInterceptTouchEvent(true)
      actionMode?.hide(Long.MAX_VALUE)
      v.invalidate()
      return true
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
      val v = currentView() ?: run { dragging = NONE; return }
      when (e.actionMasked) {
        MotionEvent.ACTION_MOVE -> drag(v, e.x - v.left - v.translationX, e.y - v.top - v.translationY)
        MotionEvent.ACTION_UP -> { drag(v, e.x - v.left - v.translationX, e.y - v.top - v.translationY); endDrag(v) } // where the finger lifted counts
        MotionEvent.ACTION_CANCEL -> endDrag(v)
      }
    }

    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
  }

  private fun attach(rv: RecyclerView?) {
    if (rv === attached) return
    detach()
    if (rv == null) return
    attached = rv
    overlay.setBounds(0, 0, Int.MAX_VALUE / 2, Int.MAX_VALUE / 2)
    rv.overlay.add(overlay)
    rv.addOnScrollListener(scroll)
    rv.addOnItemTouchListener(touches)
  }

  private fun detach() {
    val rv = attached ?: return
    attached = null
    rv.overlay.remove(overlay)
    rv.removeOnScrollListener(scroll)
    rv.removeOnItemTouchListener(touches)
    rv.invalidate()
  }

  fun isActive(msg: TGMessage?): Boolean = msg != null && msg === message

  /** Turns the message's text into a live selection (all of it). False if it cannot be mapped. */
  @JvmStatic
  fun start(controller: MessagesController, msg: TGMessage): Boolean {
    val l = msg.buildSuslikSelectionLayout() ?: return false
    if (l.isEmpty) return false
    dismiss()
    message = msg
    layout = l
    selStart = l.firstOffset()
    selEnd = l.lastOffset()
    msg.invalidate()
    // The toolbar needs the view that shows the bubble; it is known after the next draw.
    UI.post { currentView()?.let { showToolbar(it) } }
    return true
  }

  private fun currentView(): MessageView? = viewRef?.get()?.takeIf { it.message === message }

  @JvmStatic
  fun dismiss() {
    val msg = message ?: return
    message = null
    layout = null
    dragging = NONE
    hideMagnifier()
    hasAnchors = false
    detach()
    val mode = actionMode
    actionMode = null
    mode?.finish()
    msg.invalidate()
    SusSelectionDemo.dismissed(msg)
  }

  private fun selectedText(): String {
    val msg = message ?: return ""
    val text = msg.suslikSelectableText?.text ?: return ""
    val a = max(0, min(min(selStart, selEnd), text.length))
    val b = max(0, min(max(selStart, selEnd), text.length))
    // A whole table copies as its Markdown (SusCopy).
    val own = msg.message.content.textOrCaption()?.takeIf { it.text == text } ?: org.drinkless.tdlib.TdApi.FormattedText(text, emptyArray())
    return SusCopy.of(own, a, b)
  }

  // Drawing (MessageView.onDraw, after the bubble)

  @JvmStatic
  fun draw(view: MessageView, c: Canvas, msg: TGMessage) {
    if (msg !== message) return
    val l = msg.buildSuslikSelectionLayout() ?: return
    layout = l
    viewRef = WeakReference(view)
    // Drawn over the text, so never opaque (the light theme's textSelectionHighlight hid the selected words).
    fill.color = (msg.textLinkColor and 0x00FFFFFF) or ((if (Theme.isDark()) 0x6B else 0x5C) shl 24)
    for (r in l.rects(selStart, selEnd)) c.drawRect(r[0], r[1], r[2], r[3], fill)
    val a = l.caret(min(selStart, selEnd), false)
    val b = l.caret(max(selStart, selEnd), true)
    val moved = !hasAnchors || anchors[0] != a.x || anchors[1] != a.bottom || anchors[2] != b.x || anchors[3] != b.bottom
    anchors[0] = a.x; anchors[1] = a.bottom; anchors[2] = b.x; anchors[3] = b.bottom
    hasAnchors = true
    // the text slides while selection mode closes (or a swipe): the toolbar stays over the words
    if (moved && dragging == NONE && !gestureDrag) actionMode?.invalidateContentRect()
    val rv = view.findParentRecyclerView()
    val newlyAttached = rv != null && rv !== attached
    attach(rv)
    // redraw the overlay only when the handles moved (an unconditional invalidate here would loop)
    if (moved || newlyAttached) attached?.let { list -> list.post { list.invalidate() } }
  }

  /** A teardrop hanging below the line: a circle with one square corner touching the caret. */
  private fun drawHandle(c: Canvas, x: Float, bottom: Float, r: Float, left: Boolean, hit: RectF) {
    c.drawRect(x - Screen.dp(1f), bottom - Screen.dp(2f), x + Screen.dp(1f), bottom, handlePaint)
    val cx = if (left) x - r else x + r
    val cy = bottom + r
    path.reset()
    path.addCircle(cx, cy, r, Path.Direction.CW)
    if (left) path.addRect(cx, bottom, x, cy, Path.Direction.CW) else path.addRect(x, bottom, cx, cy, Path.Direction.CW)
    c.drawPath(path, handlePaint)
    val slop = Screen.dp(14f)
    hit.set(cx - r - slop, bottom - slop, cx + r + slop, cy + r + slop)
  }

  // Touch (MessageView.onTouchEvent, before anything else)

  private fun isSelectedInSelectMode(msg: TGMessage): Boolean {
    val c = msg.messagesController() ?: return false
    return c.inSelectMode() && c.isMessageSelected(msg.chatId, msg.id, msg)
  }

  /** The point is on the laid-out text of msg (with a little slop). */
  private fun overText(msg: TGMessage, x: Float, y: Float): Boolean {
    val l = msg.buildSuslikSelectionLayout() ?: return false
    val slop = Screen.dp(6f)
    return l.rects(l.firstOffset(), l.lastOffset()).any { it[0] - slop <= x && x <= it[2] + slop && it[1] - slop <= y && y <= it[3] + slop }
  }

  private fun cancelPendingLongPress() {
    pendingLongPress?.let { UI.removePendingRunnable(it) }
    pendingLongPress = null
  }

  /** Starts a selection of the word at (x, y) in msg's text, for a drag that continues in this gesture. */
  private fun startAt(view: MessageView, msg: TGMessage, x: Float, y: Float): Boolean {
    val text = msg.suslikSelectableText ?: return false
    val l = msg.buildSuslikSelectionLayout() ?: return false
    if (l.isEmpty) return false
    if (message !== msg) dismiss()
    val offset = l.offsetAt(x, y).coerceIn(l.firstOffset(), l.lastOffset())
    var w = SelectionLayout.wordAt(text.text, offset)
    if (w[1] <= w[0]) w = intArrayOf(offset, min(offset + 1, l.lastOffset()))
    message = msg
    layout = l
    viewRef = WeakReference(view)
    selStart = max(w[0], l.firstOffset()); selEnd = min(w[1], l.lastOffset())
    anchorStart = selStart; anchorEnd = selEnd
    gestureDrag = true
    charPrecision = false
    lastOffset = -1
    restingSince = SystemClock.uptimeMillis()
    actionMode?.finish()
    actionMode = null
    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    view.parent?.requestDisallowInterceptTouchEvent(true)
    view.suslikCancelTouch() // Telegram X must not also toggle the message's selection
    view.invalidate()
    val caret = l.caret(selEnd, true)
    showMagnifier(view, caret.x, (caret.top + caret.bottom) / 2f)
    return true
  }

  /** Dragging right after the long-press: extend from the anchor word by words (characters once resting). */
  private fun gestureMove(view: MessageView, x: Float, y: Float) {
    val l = layout ?: return
    val text = message?.suslikSelectableText?.text ?: return
    var o = l.offsetAt(x, y)
    val now = SystemClock.uptimeMillis()
    if (o != lastOffset) { lastOffset = o; restingSince = now } else if (!charPrecision && now - restingSince > 350) charPrecision = true
    when {
      o >= anchorEnd -> {
        if (!charPrecision) o = SelectionLayout.snapToWord(text, o, true)
        selStart = anchorStart; selEnd = o.coerceAtMost(l.lastOffset())
      }
      o <= anchorStart -> {
        if (!charPrecision) o = SelectionLayout.snapToWord(text, o, false)
        selStart = o.coerceAtLeast(l.firstOffset()); selEnd = anchorEnd
      }
      else -> { selStart = anchorStart; selEnd = anchorEnd }
    }
    val caret = l.caret(o.coerceIn(l.firstOffset(), l.lastOffset()), o >= anchorEnd)
    showMagnifier(view, caret.x, (caret.top + caret.bottom) / 2f)
    view.invalidate()
  }

  /**
   * Long-press does one thing at a time (owner: text selection drawn over a still selected message). The
   * first long-press selects the message (Telegram X); a long-press on the text of the selected message turns that into
   * a text selection, as Telegram turns its message menu into one and the Mac keeps text selection apart from Select
   * Messages. Ending it leaves nothing selected.
   */
  @JvmStatic
  fun leaveMessageSelection(msg: TGMessage) {
    if (message !== msg) return
    val c = msg.messagesController() ?: return
    if (c.inSelectMode()) c.finishSelectMode(-1)
  }

  /** A text selection is on screen (Back ends it before anything else). */
  @JvmStatic
  fun isAnyActive(): Boolean = message != null

  /** True if the event belongs to the selection. A touch on another bubble ends the selection. */
  @JvmStatic
  fun onTouch(view: MessageView, msg: TGMessage, e: MotionEvent): Boolean {
    // the drag that began with the long-press
    if (gestureDrag && msg === message) {
      when (e.actionMasked) {
        MotionEvent.ACTION_MOVE -> gestureMove(view, e.x, e.y)
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          if (e.actionMasked == MotionEvent.ACTION_UP) gestureMove(view, e.x, e.y) // where the finger lifted counts
          gestureDrag = false
          hideMagnifier()
          view.parent?.requestDisallowInterceptTouchEvent(false)
          showToolbar(view)
          leaveMessageSelection(msg) // after the finger lifts: the text must not slide under it mid-drag
          SusSelectionDemo.report(msg, selectedText())
        }
      }
      return true
    }
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        cancelPendingLongPress()
        if (isSelectedInSelectMode(msg) && overText(msg, e.x, e.y)) {
          downX = e.x; downY = e.y
          val r = Runnable {
            pendingLongPress = null
            startAt(view, msg, downX, downY)
          }
          pendingLongPress = r
          UI.post(r, ViewConfiguration.getLongPressTimeout().toLong())
        }
      }
      MotionEvent.ACTION_MOVE -> if (pendingLongPress != null) {
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) cancelPendingLongPress()
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cancelPendingLongPress()
    }
    val active = message ?: return false
    if (msg !== active) {
      if (e.actionMasked == MotionEvent.ACTION_DOWN && dragging == NONE) dismiss()
      return false
    }
    if (dragging != NONE) return true
    val l = layout ?: return false
    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
      // a tap inside the selection keeps it; anywhere else in the bubble ends it (back to message selection)
      val inside = l.rects(selStart, selEnd).any { it[0] <= e.x && e.x <= it[2] && it[1] <= e.y && e.y <= it[3] }
      if (!inside) dismiss()
      return inside && pendingLongPress == null
    }
    return false
  }

  private fun drag(view: MessageView, x: Float, y: Float) {
    if (dragging == NONE) return
    val l = layout ?: return
    val text = message?.suslikSelectableText?.text ?: return
    // the finger is on the handle, below the line: aim where the caret was relative to it when the handle was taken
    // (a fixed 26 dp lift reached the line above at small text sizes)
    var offset = l.offsetAt(x - grabDx, y - grabDy)
    val now = SystemClock.uptimeMillis()
    if (offset != lastOffset) {
      lastOffset = offset
      restingSince = now
    } else if (!charPrecision && now - restingSince > 350) {
      charPrecision = true // resting inside a word: from now on, single characters
    }
    if (!charPrecision) offset = SelectionLayout.snapToWord(text, offset, dragging == END)
    if (dragging == START) selStart = min(offset, selEnd - 1).coerceAtLeast(l.firstOffset())
    else selEnd = max(offset, selStart + 1).coerceAtMost(l.lastOffset())
    val caret = l.caret(if (dragging == START) selStart else selEnd, dragging == END)
    showMagnifier(view, caret.x, (caret.top + caret.bottom) / 2f)
    view.invalidate()
  }

  private fun endDrag(view: MessageView) {
    if (dragging == NONE) return
    dragging = NONE
    hideMagnifier()
    attached?.parent?.requestDisallowInterceptTouchEvent(false)
    if (actionMode == null) showToolbar(view) else { actionMode?.invalidateContentRect(); actionMode?.hide(0) }
    SusSelectionDemo.report(message, selectedText())
  }

  private fun showMagnifier(view: View, x: Float, y: Float) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    val m = magnifier ?: Magnifier(view).also { magnifier = it }
    m.show(x, y)
  }

  private fun hideMagnifier() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) magnifier?.dismiss()
    magnifier = null
  }

  // Floating toolbar

  private const val ITEM_COPY = 1
  private const val ITEM_SHARE = 2
  private const val ITEM_ALL = 3
  private const val ITEM_QUOTE = 4
  private const val ITEM_COMMENT = 5

  /** Quote is offered where Telegram offers Reply: a sent message of a chat with a composer (not a transcript). */
  private fun canQuote(msg: TGMessage): Boolean =
    msg.canReplyTo() && !me.jagajaga.suslik.core.LocalChats.isLocal(msg.chatId) && msg.messagesController().canWriteMessages()

  /** Telegram's reply bar for the bubble with the selected part as its quote. */
  private fun quote(msg: TGMessage) {
    val text = msg.suslikSelectableText?.text ?: return
    val a = max(0, min(min(selStart, selEnd), text.length))
    val part = selectedText()
    if (part.isBlank()) return
    val trimmed = part.trim()
    val position = a + part.indexOf(trimmed)
    val q = org.drinkless.tdlib.TdApi.InputTextQuote(org.drinkless.tdlib.TdApi.FormattedText(trimmed, arrayOf()), position)
    msg.messagesController().suslikReply(msg.newestMessage, q)
  }

  /** The emulator: a live selection of [from, to) with its toolbar, as the gesture leaves it. */
  @JvmStatic
  fun demoSelect(controller: MessagesController, msg: TGMessage, from: Int, to: Int) {
    if (start(controller, msg)) {
      selStart = from
      selEnd = to
      msg.invalidate()
    }
  }

  private fun showToolbar(view: MessageView) {
    if (message == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
    actionMode = view.startActionMode(object : ActionMode.Callback2() {
      override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        // Copy, Comment and Quote first: the floating toolbar moves what does not fit at 360 dp into its overflow.
        val inChat = message?.let { canQuote(it) } == true
        menu.add(Menu.NONE, ITEM_COPY, 0, android.R.string.copy)
        if (inChat) menu.add(Menu.NONE, ITEM_COMMENT, 1, "Comment")
        if (inChat) menu.add(Menu.NONE, ITEM_QUOTE, 2, "Quote")
        menu.add(Menu.NONE, ITEM_SHARE, 3, SusStrings.get(SusStrings.SHARE))
        menu.add(Menu.NONE, ITEM_ALL, 4, android.R.string.selectAll)
        return true
      }

      override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

      override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        val ctx = view.context
        when (item.itemId) {
          ITEM_COPY -> {
            copy(ctx, selectedText())
            dismiss()
          }
          ITEM_SHARE -> {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, selectedText())
            ctx.startActivity(Intent.createChooser(send, SusStrings.get(SusStrings.SHARE)))
            dismiss()
          }
          ITEM_QUOTE -> {
            val msg = message
            if (msg != null) quote(msg)
            dismiss()
          }
          ITEM_COMMENT -> {
            val msg = message
            val a = min(selStart, selEnd)
            val b = max(selStart, selEnd)
            dismiss()
            if (msg != null) me.jagajaga.suslik.ui.comments.SusComments.compose(msg, a, b)
          }
          ITEM_ALL -> {
            layout?.let { selStart = it.firstOffset(); selEnd = it.lastOffset() }
            view.invalidate()
            mode.invalidateContentRect()
          }
        }
        return true
      }

      override fun onDestroyActionMode(mode: ActionMode) {
        if (actionMode === mode) {
          actionMode = null
          dismiss() // back pressed or toolbar closed: the selection goes with it
        }
      }

      override fun onGetContentRect(mode: ActionMode, v: View, outRect: Rect) {
        val rects = layout?.rects(selStart, selEnd).orEmpty()
        if (rects.isEmpty()) { outRect.set(0, 0, v.width, v.height); return }
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (q in rects) { l = min(l, q[0]); t = min(t, q[1]); r = max(r, q[2]); b = max(b, q[3]) }
        outRect.set(l.toInt(), t.toInt(), r.toInt(), b.toInt())
      }
    }, ActionMode.TYPE_FLOATING)
  }

  private fun copy(ctx: Context, text: String) {
    if (text.isEmpty()) return
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("text", text))
    if (Build.VERSION.SDK_INT < 33) UI.showToast(org.thunderdog.challegram.R.string.CopiedText, Toast.LENGTH_SHORT)
  }
}
