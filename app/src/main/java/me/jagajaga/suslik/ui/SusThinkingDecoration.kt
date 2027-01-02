/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.TdFactory
import me.jagajaga.suslik.core.ThinkingSteps
import me.jagajaga.suslik.ui.glass.DeepGlass
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveChat
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The bot's live work in a chat: its thinking steps, and its background work ([SusBackgroundCards]: tasks it runs as
 * sub-agents), one look ([SusLivePainter]). Thinking steps (ChatGPT's "thinking", Telegram-styled) are drawn by the
 * messages list itself so it scrolls
 * with the messages and needs no extra views:
 *
 * - while the bot works: an incoming-bubble-like element right under the newest message, where the reply will appear:
 *   the kind's icon, the current step with a shimmer sweeping across it ([SusShimmer], dithered), the elapsed time and
 *   a chevron. A tap expands it into the list of steps so far (icon, label, a check when done, a spinner on the running
 *   one) and back.
 * - when the reply starts: it fades and collapses into one small pill ("Thought for 23 s"), in the same gap, so the
 *   reply arrives under it with no jump; once the turn is over the pill belongs to the reply (space above it) and stays
 *   there, also after scrolling or reopening the chat ([ThinkingSteps] keeps finished runs). A tap on the pill, or
 *   "Show steps" on the reply, opens the steps in a sheet ([SusThinkingSheet]).
 *
 * Space is made with item offsets (below the anchor message while live, above the reply afterwards), so heights
 * animate as list layout; the shimmer only redraws the list (no layout) and only while the element is on screen.
 */
class SusThinkingDecoration private constructor(private val c: MessagesController, private val list: RecyclerView) :
  RecyclerView.ItemDecoration(), RecyclerView.OnItemTouchListener, ThinkingSteps.Listener {

  companion object {
    private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f) // Material "emphasized decelerate"
    private const val MAX_ROWS = 10
    /** After a reconnect the server sends the turns still at work right after its hello: no blink for those. */
    private const val REPLAY_MS = 1500L

    /** One per messages list. */
    @JvmStatic
    fun attach(c: MessagesController, list: RecyclerView, chatId: Long) {
      var d: SusThinkingDecoration? = null
      for (i in 0 until list.itemDecorationCount) (list.getItemDecorationAt(i) as? SusThinkingDecoration)?.let { d = it }
      val deco = d ?: SusThinkingDecoration(c, list).also {
        list.addItemDecoration(it)
        list.addOnItemTouchListener(it)
        ThinkingSteps.addListener(it)
        me.jagajaga.suslik.core.BackgroundWork.addListener(it.background)
        list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
          override fun onViewAttachedToWindow(v: View) { ThinkingSteps.addListener(it); it.checkLive(); me.jagajaga.suslik.core.BackgroundWork.addListener(it.background) }
          override fun onViewDetachedFromWindow(v: View) { ThinkingSteps.removeListener(it); me.jagajaga.suslik.core.BackgroundWork.removeListener(it.background) }
        })
      }
      deco.setChat(chatId)
    }

    /** Demo captures: open the live element expanded. */
    @JvmStatic var demoExpanded = false
  }

  private var chatId = 0L

  /** The live run on screen (also while it fades into the pill), else null. */
  private var run: ThinkingSteps.Run? = null
  /** Message the live element hangs under (frozen once the reply starts, so it stays in the same gap). */
  private var anchor: TGMessage? = null
  /** The newest message while the bot worked (the reply may land a frame before "answering" does). */
  private var workingAnchor: TGMessage? = null
  private var expanded = false

  /** 0 = gone, 1 = the live element; between = appearing or turning into the pill. */
  private var presence = 0f
  /** 1 = steps list open. */
  private var expand = 0f
  /** The pill left behind (0 none, 1 shown) while the live element leaves. */
  private var leaving = false
  private var presenceAnim: ValueAnimator? = null
  private var expandAnim: ValueAnimator? = null

  private val liveRect = RectF()
  private val pillRects = ArrayList<Pair<RectF, ThinkingSteps.Run>>()
  private var downX = 0f
  private var downY = 0f
  private var downTarget: Any? = null

  private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
  private val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
  private val shimmer = SusShimmer()
  private val tmp = RectF()
  private val painter = SusLivePainter(list)
  /** Background work, under the live element (same look, same list space). */
  internal val background = SusBackgroundCards(c, list, painter, shimmer, { relayout() }, { v -> liveGapUnder(v) })

  private fun setChat(id: Long) {
    background.setChat(id)
    if (chatId == id) return
    chatId = id
    anchor = null
    workingAnchor = null
    expanded = demoExpanded
    expand = if (expanded) 1f else 0f
    presenceAnim?.cancel()
    val live = ThinkingSteps.live(id)
    run = live?.takeIf { it.working() }
    presence = if (run != null) 1f else 0f
    leaving = false
    relayout()
  }

  // ------------------------------------------------------------------ state

  override fun onRun(run: ThinkingSteps.Run) {
    if (run.chatId != chatId) return
    UI.post { if (!c.isDestroyed && run.chatId == chatId) apply(run) }
  }

  override fun onDropped(chatId: Long) {
    if (chatId == this.chatId) UI.post({ checkLive() }, REPLAY_MS)
  }

  /** The element on screen goes when its turn is over and the end never came here (missed while disconnected). */
  private fun checkLive() {
    val cur = run ?: return
    if (c.isDestroyed || leaving || ThinkingSteps.live(chatId)?.runId == cur.runId) return
    presenceAnim?.cancel()
    presenceAnim = null
    presence = 0f
    run = null
    anchor = null
    workingAnchor = null
    relayout()
  }

  private fun apply(next: ThinkingSteps.Run) {
    val cur = run
    if (cur != null && cur.runId != next.runId && next.startedAt < cur.startedAt) return // a late snapshot of an older turn
    if (next.working()) {
      val fresh = cur == null || cur.runId != next.runId || leaving
      run = next
      if (fresh) {
        anchor = null
        workingAnchor = null
        leaving = false
        if (cur == null || cur.runId != next.runId) expanded = demoExpanded
        expand = if (expanded) 1f else 0f
        animatePresence(1f)
      } else {
        relayout() // rows changed
      }
      return
    }
    // The reply started (or the turn ended): the live element turns into the pill and stays in its gap.
    if (cur == null || cur.runId != next.runId) {
      if (!next.done()) return
      // Finished while not shown here (the chat was opened late): only the reply's pill, from the store.
      relayout()
      return
    }
    run = next
    if (!leaving) {
      leaving = true
      anchor = anchor ?: workingAnchor ?: newestMessage()
      animatePresence(0f)
    } else if (presence == 0f) {
      settle()
    }
  }

  /** The pill moves from the anchor's bottom to the reply's top once the turn is over (same gap, so nothing moves). */
  private fun settle() {
    val r = run ?: return
    if (presence > 0f || !r.done()) return
    run = null
    anchor = null
    workingAnchor = null
    leaving = false
    relayout()
  }

  private fun animatePresence(to: Float) {
    presenceAnim?.cancel()
    if (presence == to) { relayout(); if (to == 0f) settle(); return }
    presenceAnim = ValueAnimator.ofFloat(presence, to).apply {
      // Appearing: a little slower than leaving; leaving must not hold the reply back.
      duration = if (to > 0f) 320L else 360L
      interpolator = EASE
      addUpdateListener { presence = it.animatedValue as Float; relayout() }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: android.animation.Animator) {
          if (presenceAnim !== animation) return
          presenceAnim = null
          if (presence == 0f) settle()
        }
      })
      start()
    }
  }

  private fun toggleExpanded() {
    expanded = !expanded
    expandAnim?.cancel()
    expandAnim = ValueAnimator.ofFloat(expand, if (expanded) 1f else 0f).apply {
      duration = 280L
      interpolator = EASE
      addUpdateListener { expand = it.animatedValue as Float; relayout() }
      start()
    }
  }

  private fun relayout() {
    if (list.isComputingLayout) list.post { list.invalidateItemDecorations() } else list.invalidateItemDecorations()
  }

  // ------------------------------------------------------------------ geometry

  private fun dp(v: Float) = Screen.dp(v).toFloat()
  private val headerH get() = dp(if (DeepGlass.on()) 30f else 40f)
  private val rowH get() = dp(32f)
  private val gapV get() = dp(4f)
  private val pillH get() = dp(22f)
  // Deep glass: the line sits close above the text (the mockup's 5 dp; the reply's own top padding is part of that).
  private val pillArea get() = if (DeepGlass.on()) pillH else pillH + dp(8f)

  private fun rows(r: ThinkingSteps.Run) = ThinkingSteps.visibleSteps(r, MAX_ROWS)

  private fun liveHeight(r: ThinkingSteps.Run): Float {
    val rows = rows(r).size
    return headerH + expand * (if (rows > 0) rows * rowH + dp(6f) else 0f)
  }

  /** The gap under the anchor: the live element (presence) blending into the pill's area. */
  private fun gap(r: ThinkingSteps.Run): Int {
    val rest = if (leaving && r.steps.isNotEmpty()) pillArea else 0f
    val live = liveHeight(r) + gapV * 2
    return (rest + (live - rest) * presence).roundToInt()
  }

  private fun newestMessage(): TGMessage? {
    for (i in 0 until list.childCount) {
      val v = list.getChildAt(i)
      val p = list.getChildAdapterPosition(v)
      if (p == 0) return (v as? MessageView)?.message
    }
    return null
  }

  private fun isAnchor(m: TGMessage, position: Int): Boolean {
    val a = anchor
    return if (a != null) a === m else position == 0
  }

  /** The finished steps of a reply, unless that reply's pill is still in the live gap. */
  private fun pillRun(m: TGMessage): ThinkingSteps.Run? {
    if (m.isOutgoing || m.chatId != chatId) return null
    for (msg in m.allMessages) {
      val r = ThinkingSteps.forMessage(chatId, TdFactory.toGatewayMessageId(msg.id)) ?: continue
      if (run != null && run!!.runId == r.runId) return null
      return r
    }
    return null
  }

  /** The live element's space under [view] now (0 when it is not there): background work goes below it. */
  fun liveGapUnder(view: View): Int {
    val m = (view as? MessageView)?.message ?: return 0
    val r = run ?: return 0
    if (m.chatId != chatId || !(presence > 0f || leaving) || !isAnchor(m, list.getChildAdapterPosition(view))) return 0
    return gap(r)
  }

  override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
    val m = (view as? MessageView)?.message ?: return
    if (m.chatId != chatId) return
    val r = run
    if (r != null && (presence > 0f || leaving) && isAnchor(m, parent.getChildAdapterPosition(view))) {
      outRect.bottom = gap(r)
      if (!leaving) workingAnchor = m
    }
    if (pillRun(m) != null) outRect.top = pillArea.roundToInt()
    outRect.bottom += background.spaceUnder(m, parent.getChildAdapterPosition(view)).roundToInt()
  }

  // ------------------------------------------------------------------ drawing

  override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
    pillRects.clear()
    liveRect.setEmpty()
    val r = run
    var left = Screen.dp(8f).toFloat()
    var dateBg = 0
    var dateText = 0
    var bubbles = true
    // The incoming bubbles' left edge and the date pill colours, from any message on screen.
    for (i in 0 until parent.childCount) {
      val m = (parent.getChildAt(i) as? MessageView)?.message ?: continue
      bubbles = m.useBubbles()
      if (dateBg == 0) { dateBg = m.bubbleDateBackgroundColor; dateText = m.bubbleDateTextColor }
      if (!m.isOutgoing && bubbles) { left = m.actualLeftContentEdge.toFloat(); break }
      if (!bubbles) { left = m.contentX.toFloat(); break }
    }
    if (DeepGlass.on()) left = dp(ExpressiveChat.SIDE)
    var animating = false
    for (i in 0 until parent.childCount) {
      val v = parent.getChildAt(i)
      val m = (v as? MessageView)?.message ?: continue
      if (m.chatId != chatId) continue
      val ty = v.translationY
      pillRun(m)?.let { pr ->
        val bottom = v.top + ty
        drawPill(canvas, pr, left, bottom - pillArea + (if (DeepGlass.on()) 0f else dp(4f)), 1f, dateBg, dateText)
      }
      if (r != null && (presence > 0f || leaving) && isAnchor(m, parent.getChildAdapterPosition(v))) {
        val top = v.bottom + ty
        if (leaving && r.steps.isNotEmpty() && presence < 1f) {
          drawPill(canvas, r, left, top + dp(4f), ((1f - presence) - 0.35f).coerceIn(0f, 0.65f) / 0.65f, dateBg, dateText)
        }
        if (presence > 0f) {
          drawLive(canvas, r, left, top + gapV, top + gap(r), parent.width, bubbles)
          animating = true
        }
      }
    }
    if (background.draw(canvas, parent, left, bubbles, dateBg, dateText)) animating = true
    if (animating) parent.postInvalidateOnAnimation() // shimmer and elapsed time
  }

  private fun drawPill(canvas: Canvas, r: ThinkingSteps.Run, left: Float, top: Float, alpha: Float, bg: Int, fg: Int) {
    if (alpha <= 0f) return
    if (DeepGlass.on()) {
      // Deep glass: a plain grey line above the reply, on the text's own left edge: no pill.
      val line = ThinkingSteps.thoughtFor(r)
      smallPaint.typeface = Fonts.getRobotoRegular()
      smallPaint.textSize = dp(13f)
      smallPaint.color = withAlpha(Theme.getColor(ColorId.bubbleIn_time), alpha)
      val x = dp(ExpressiveChat.TEXT_SIDE)
      val w = smallPaint.measureText(line)
      val cy = top + pillH / 2
      canvas.drawText(line, x, cy - (smallPaint.descent() + smallPaint.ascent()) / 2, smallPaint)
      // The chevron: drawn, so it sits on the text's middle in any font.
      val cx = x + w + dp(9f)
      arc.style = android.graphics.Paint.Style.STROKE
      arc.strokeWidth = dp(1.6f)
      arc.strokeCap = android.graphics.Paint.Cap.ROUND
      arc.color = withAlpha(Theme.getColor(ColorId.bubbleIn_time), alpha)
      canvas.drawLine(cx - dp(2.5f), cy - dp(5f), cx + dp(2.5f), cy, arc)
      canvas.drawLine(cx + dp(2.5f), cy, cx - dp(2.5f), cy + dp(5f), arc)
      tmp.set(x, top, cx + dp(5f), top + pillH)
      if (alpha >= 1f) pillRects.add(RectF(tmp).apply { inset(-dp(6f), -dp(6f)) } to r)
      return
    }
    val text = ThinkingSteps.thoughtFor(r) + "  ›"
    smallPaint.typeface = Fonts.getRobotoMedium()
    smallPaint.textSize = dp(12f)
    val w = smallPaint.measureText(text) + dp(16f)
    tmp.set(left, top, left + w, top + pillH)
    painter.pill(canvas, tmp, if (bg != 0) bg else Theme.getColor(ColorId.bubble_date), alpha)
    smallPaint.color = withAlpha(if (fg != 0) fg else Theme.getColor(ColorId.bubble_dateText), alpha)
    canvas.drawText(text, left + dp(8f), top + pillH / 2 - (smallPaint.descent() + smallPaint.ascent()) / 2, smallPaint)
    if (alpha >= 1f) pillRects.add(RectF(tmp).apply { inset(-dp(6f), -dp(4f)) } to r)
  }

  private fun drawLive(canvas: Canvas, r: ThinkingSteps.Run, bubbleLeft: Float, top: Float, clipBottom: Float, parentWidth: Int, bubbles: Boolean) {
    val now = System.currentTimeMillis()
    var left = bubbleLeft
    // Leaving: the content fades out in the first part, then the space closes (never over the reply under it).
    val alpha = if (leaving) ((presence - 0.4f) / 0.6f).coerceIn(0f, 1f) else (presence / 0.8f).coerceIn(0f, 1f)
    if (alpha <= 0f) return
    // The Deep themes: no bubble; the working flower at the cards' edge, the words beside it, the steps under them.
    val deep = DeepGlass.on()
    if (deep) left = dp(ExpressiveChat.SIDE)
    val pad = if (deep) dp(4f) else dp(12f)
    val textGap = if (deep) dp(if (Expressive.oneUi()) 7f else 12f) else dp(10f)
    val icon = dp(18f)
    val maxW = min(parentWidth - left - (if (deep) dp(ExpressiveChat.SIDE) else dp(48f)), dp(440f))
    val text = ThinkingSteps.currentText(r)
    val elapsed = ThinkingSteps.elapsed(r, now)
    textPaint.typeface = if (deep) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
    textPaint.textSize = dp(if (deep) 14.5f else 15f)
    smallPaint.typeface = Fonts.getRobotoRegular()
    smallPaint.textSize = dp(13f)
    val elapsedW = smallPaint.measureText(elapsed)
    val fixed = pad + icon + textGap + dp(8f) + elapsedW + dp(8f) + icon + pad
    val textW = min(textPaint.measureText(text), maxW - fixed)
    val collapsedW = fixed + textW
    val width = collapsedW + (maxW - collapsedW) * expand
    val height = liveHeight(r) * (0.6f + 0.4f * presence) // shrinks a little as it leaves
    liveRect.set(left, top, left + width, top + height)

    val fg = Theme.getColor(ColorId.bubbleIn_text)
    val light = Theme.getColor(ColorId.bubbleIn_time)
    val accent = Theme.getColor(ColorId.bubbleIn_textLink)
    val radius = min(dp(Theme.getBubbleDefaultRadius()), headerH / 2)
    canvas.save()
    canvas.clipRect(liveRect.left - dp(2f), liveRect.top - dp(2f), liveRect.right + dp(2f), min(liveRect.bottom + dp(2f), clipBottom))
    if (bubbles && !deep) painter.bubble(canvas, liveRect, radius, alpha)
    // Header: icon, shimmering step, elapsed, chevron.
    val cy = top + headerH / 2
    val cur = r.current()
    val mark = dp(if (Expressive.oneUi()) 10.5f else 13f)
    if (deep) ExpressiveChat.drawWorking(canvas, left + mark, cy, mark, now, Expressive.roles().primary, alpha)
    else drawIcon(canvas, SusThinking.icon(cur?.kind ?: "thinking"), left + pad, cy - icon / 2, withAlpha(accent, alpha))
    val tx = left + pad + icon + textGap
    val label = TextUtils.ellipsize(text, textPaint, textW, TextUtils.TruncateAt.END).toString()
    val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2
    shimmer.draw(canvas, label, tx, baseline, textPaint, light, fg, alpha, now)
    smallPaint.color = withAlpha(light, alpha)
    val ex = tx + textPaint.measureText(label) + dp(8f)
    canvas.drawText(elapsed, ex, cy - (smallPaint.descent() + smallPaint.ascent()) / 2, smallPaint)
    canvas.save()
    val chx = left + width - pad - icon / 2
    canvas.rotate(180f * expand, chx, cy)
    drawIcon(canvas, R.drawable.baseline_keyboard_arrow_down_24, chx - icon / 2, cy - icon / 2, withAlpha(light, alpha))
    canvas.restore()

    // Steps so far.
    if (expand > 0f) {
      val rowsAlpha = alpha * ((expand - 0.25f) / 0.75f).coerceIn(0f, 1f)
      var y = top + headerH
      textPaint.typeface = Fonts.getRobotoRegular()
      if (!deep) {
        fill.color = withAlpha(Theme.getColor(ColorId.bubbleIn_separator), rowsAlpha)
        canvas.drawRect(left + pad, y, left + width - pad, y + max(1f, dp(0.5f)), fill)
      }
      y += dp(3f)
      textPaint.textSize = dp(14f)
      val labelW = width - pad * 2 - icon * 2 - dp(20f)
      for (s in rows(r)) {
        val ry = y + rowH / 2
        drawIcon(canvas, SusThinking.icon(s.kind), left + pad, ry - icon / 2, withAlpha(light, rowsAlpha))
        val rowText = SusThinking.rowText(s)
        val t = TextUtils.ellipsize(rowText, textPaint, labelW, TextUtils.TruncateAt.END).toString()
        val rb = ry - (textPaint.descent() + textPaint.ascent()) / 2
        if (s.running()) shimmer.draw(canvas, t, tx, rb, textPaint, light, fg, rowsAlpha, now)
        else { textPaint.color = withAlpha(fg, rowsAlpha); textPaint.shader = null; canvas.drawText(t, tx, rb, textPaint) }
        val sx = left + width - pad - icon
        when {
          s.failed() -> drawIcon(canvas, R.drawable.baseline_close_18, sx, ry - icon / 2, withAlpha(Theme.getColor(ColorId.iconNegative), rowsAlpha))
          s.running() -> drawSpinner(canvas, sx + icon / 2, ry, dp(6.5f), withAlpha(accent, rowsAlpha), now)
          else -> drawIcon(canvas, R.drawable.baseline_check_18, sx, ry - icon / 2, withAlpha(accent, rowsAlpha))
        }
        y += rowH
      }
    }
    canvas.restore()
  }

  private fun drawIcon(canvas: Canvas, res: Int, x: Float, y: Float, color: Int) = painter.icon(canvas, res, x, y, color, dp(18f))

  private fun drawSpinner(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, now: Long) = painter.spinner(canvas, cx, cy, r, color, now)

  private fun withAlpha(color: Int, alpha: Float): Int = SusLivePainter.withAlpha(color, alpha)

  // ------------------------------------------------------------------ taps

  override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
    background.onTouch(rv, e)
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        downX = e.x; downY = e.y
        downTarget = if (presence >= 1f && liveRect.contains(e.x, e.y)) liveRect else pillRects.firstOrNull { it.first.contains(e.x, e.y) }?.second
      }
      MotionEvent.ACTION_MOVE -> {
        val slop = ViewConfiguration.get(rv.context).scaledTouchSlop
        if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) downTarget = null
      }
      MotionEvent.ACTION_UP -> {
        val t = downTarget
        downTarget = null
        if (t === liveRect) { toggleExpanded(); return false }
        if (t is ThinkingSteps.Run) { SusThinkingSheet.show(c, t); return false }
      }
      MotionEvent.ACTION_CANCEL -> downTarget = null
    }
    return false
  }

  override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {}
  override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}

}

/**
 * The one look of the bot's live elements in a chat (thinking steps, background work): an incoming-bubble-like card,
 * a pill in the date pill's colours, Telegram X's icons tinted, a small spinner.
 */
internal class SusLivePainter(private val list: RecyclerView) {
  companion object {
    fun withAlpha(color: Int, alpha: Float): Int {
      val a = ((color ushr 24) * alpha.coerceIn(0f, 1f)).roundToInt()
      return (color and 0x00ffffff) or (a shl 24)
    }
  }

  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
  private val tmp = RectF()
  private val icons = HashMap<Int, android.graphics.drawable.Drawable?>()

  /** An incoming bubble's background and outline (the theme's), [radius] at most the bubble's own. */
  fun bubble(canvas: Canvas, rect: RectF, radius: Float, alpha: Float) {
    if (DeepGlass.on()) {
      ExpressiveChat.drawRound(canvas, rect.left, rect.top, rect.right, rect.bottom, radius, withAlpha(ExpressiveChat.bubbleIn(), alpha))
      return
    }
    fill.color = withAlpha(Theme.getColor(ColorId.bubbleIn_background), alpha)
    canvas.drawRoundRect(rect, radius, radius, fill)
    if (Theme.getBubbleOutlineFactor() > 0f) {
      stroke.strokeWidth = max(1f, Screen.dp(Theme.getBubbleOutlineSize()).toFloat())
      stroke.color = withAlpha(Theme.getColor(ColorId.bubbleIn_outline), alpha * Theme.getBubbleOutlineFactor())
      canvas.drawRoundRect(rect, radius, radius, stroke)
    }
  }

  /** A fully rounded pill (the date pill's shape) in [color]. */
  fun pill(canvas: Canvas, rect: RectF, color: Int, alpha: Float) {
    fill.color = withAlpha(color, alpha)
    canvas.drawRoundRect(rect, rect.height() / 2, rect.height() / 2, fill)
  }

  fun icon(canvas: Canvas, res: Int, x: Float, y: Float, color: Int, size: Float) {
    val d = icons.getOrPut(res) { Drawables.get(list.resources, res) } ?: return
    canvas.save()
    canvas.translate(x, y)
    val s = size / max(1, d.minimumWidth).toFloat()
    canvas.scale(s, s)
    Drawables.draw(canvas, d, 0f, 0f, Paints.getPorterDuffPaint(color))
    canvas.restore()
  }

  fun spinner(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, now: Long) {
    stroke.color = color
    stroke.strokeWidth = Screen.dp(2f).toFloat()
    tmp.set(cx - r, cy - r, cx + r, cy + r)
    canvas.drawArc(tmp, (now % 1000L) * 0.36f, 270f, false, stroke)
  }
}
